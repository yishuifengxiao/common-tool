package com.yishuifengxiao.common.tool.smartcard;

import com.yishuifengxiao.common.tool.exception.UncheckedException;
import com.yishuifengxiao.common.tool.lang.Hex;
import com.yishuifengxiao.common.tool.lang.TLV;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import javax.smartcardio.CardChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * eSIM ES10a / ES10b / ES10c 功能封装工具类（基于 SGP.22 v3.1 标准）。
 *
 * <p><b>通道策略（全局强制）</b>：</p>
 * <ul>
 *     <li>每次操作通过 {@link SmartCard#cardChannel()} 获取“当前通道”。</li>
 *     <li>若 {@link SmartCard} 实例已绑定有效通道，则直接复用该通道，工具类从不关闭它。</li>
 *     <li>若尚未绑定，{@link SmartCard#cardChannel()} 会打开新通道并绑定为当前通道，后续操作复用该通道。</li>
 * </ul>
 *
 * <p><b>ISD-R 自动选择</b>：ES10a/b/c 命令必须发往 eUICC 的 ISD-R 应用。每次操作前会调用
 * {@link SmartCard#ensureIsrSelected()} 确保当前通道已选中 ISD-R。<b>同一逻辑通道只执行一次
 * SELECT_ISR</b>，后续操作直接复用；通道失效重连或重新打开后标记自动复位，会在新通道上重新
 * 选择一次，从而避免反复 SELECT_ISR 改变卡片应用状态。</p>
 *
 * <p><b>APDU 承载方式</b>：SGP.22 ES10a/b/c 统一使用 STORE DATA APDU 承载，
 * 格式为 {@code CLA E2 91 00 Lc [ASN.1 DER Request]}。发送前按 ISO/IEC 7816-4
 * 通道编码规则重写 CLA，确保命令在当前逻辑通道执行。</p>
 *
 * <p><b>自动拉取</b>：所有命令强制 {@code autoPull = true}，正确处理 {@code 61XX}/{@code 91XX}。</p>
 *
 * <p><b>标准版本说明</b>：本实现以 SGP.22 v3.1 为基准。对于 v3.1 中发生标签变更的
 * 功能（如 {@code eUICCMemoryReset}），在对应方法注释中明确标注了版本差异。</p>
 *
 * @author yishui
 * @version 1.1.0
 * @date 2026/11/29
 */
@Slf4j
public class Es10Util {

    /**
     * STORE DATA 基础 CLA（未按通道调整前）
     */
    private static final int BASE_STORE_DATA_CLA = 0x80;
    /**
     * STORE DATA 的 INS
     */
    private static final int STORE_DATA_INS = 0xE2;
    /**
     * STORE DATA 的 P1，ES10 命令使用 0x91（最后块）
     */
    private static final int STORE_DATA_P1 = 0x91;
    /**
     * STORE DATA 的 P2，块号
     */
    private static final int STORE_DATA_P2 = 0x00;
    /**
     * DER UTF8String 标签
     */
    private static final String TAG_UTF8STRING = "0C";
    /**
     * DER OCTET STRING 标签
     */
    private static final String TAG_OCTET_STRING = "04";
    /**
     * DER INTEGER 标签
     */
    private static final String TAG_INTEGER = "02";
    /**
     * 上下文标签 [0]（primitive）
     */
    private static final String TAG_CTX_0 = "80";
    /**
     * GetEID 响应中的 EID 标签（[APPLICATION 26] = 0x5A）
     */
    private static final String TAG_EID = "5A";
    /**
     * NotificationMetadata 标签（[47] SEQUENCE = 0xBF2F）
     */
    private static final String TAG_NOTIFICATION_METADATA = "BF2F";
    /**
     * 状态字 6A82：文件或应用未找到（ISD-R 未选中时常见）
     */
    private static final String SW_APP_NOT_SELECTED = "6A82";

    private final SmartCard smartCard;

    /**
     * @param smartCard 已连接的 SmartCard 实例，不能为 {@code null}
     */
    public Es10Util(SmartCard smartCard) {
        if (null == smartCard) {
            throw new UncheckedException("SmartCard 实例不能为空");
        }
        this.smartCard = smartCard;
    }

    /**
     * 返回本工具类构造时绑定的 {@link SmartCard} 实例。
     *
     * <p>该实例承载了通道管理、ISD-R 选择、APDU 发送等底层能力，是所有 ES10 命令的
     * 执行载体。调用方可以通过此方法访问底层对象，但其生命周期（连接、通道、ISD-R 状态）
     * 由 {@link SmartCard} 自身管理，本工具类不会主动关闭它。</p>
     *
     * @return 已绑定的 {@link SmartCard} 实例，构造后永不为 {@code null}
     */
    public SmartCard smartCard() {
        return this.smartCard;
    }

    /**
     * 获取当前操作使用的通道。
     *
     * <p>先通过 {@link SmartCard#ensureIsrSelected()} 确保当前通道已选择 ISD-R
     * （同一通道只会执行一次 SELECT_ISR），再复用已绑定通道；若不存在，则由
     * {@link SmartCard#cardChannel()} 新建并绑定。工具类不会关闭返回的通道。</p>
     */
    private CardChannel currentChannel() {
        this.smartCard.ensureIsrSelected();
        return this.smartCard.cardChannel();
    }

    // ==================== ES10a ====================

    /**
     * Function (ES10a): GetEuiccConfiguredAddresses。
     *
     * <p>请求 ASN.1 为空 SEQUENCE，标签 {@code BF3C}：{@code BF3C00}。</p>
     *
     * <p>响应：{@code EuiccConfiguredAddressesResponse ::= [60] SEQUENCE {
     * defaultDpAddress UTF8String OPTIONAL, rootDsAddress UTF8String }}。</p>
     *
     * @return 包含 defaultDpAddress（可能为 null）、rootDsAddress 与原始响应节点的结果；
     * {@code getTlvNode()} 返回 {@code BF3C} 最外层节点，{@code getTlvNode().tlvVal()}
     * 为完整的 {@code EuiccConfiguredAddressesResponse} TLV.
     * 例如:(defaultDpAddress=consumer.rsp.world, defaultDpAddressHex=636F6E73756D65722E7273702E776F726C64,
     * rootDsAddress=lpa.ds.gsma.com, rootDsAddressHex=6C70612E64732E67736D612E636F6D,
     * tlvNode=TlvNode[tag=BF3C, value=8012636F6E73756D65722E7273702E776F726C64810F6C70612E64732E67736D612E636F6D])
     */
    public EuiccConfiguredAddresses getEuiccConfiguredAddresses() {
        CardChannel channel = currentChannel();
        String responseData = executeStoreData("BF3C00", channel);
        return parseConfiguredAddresses(responseData);
    }

    // ==================== ES10b ====================

    /**
     * Function (ES10b): GetEUICCChallenge。
     *
     * <p>请求 ASN.1 为空，标签 {@code BF2E}：{@code BF2E00}。</p>
     *
     * <p>响应：{@code GetEuiccChallengeResponse ::= [46] SEQUENCE {
     * euiccChallenge OCTET STRING }}。euiccChallenge 为 16 字节随机数（32 个 hex 字符）。</p>
     *
     * @return euiccChallenge 的 OCTET STRING 节点；{@code value()} 为 challenge hex，
     * {@code tlvVal()} 为包含 {@code 04} 标签的完整 TLV.
     * 例如 TlvNode[tag=80, value=41D3C72580D1187DF8BD66A863F20CC7]
     * @throws UncheckedException 响应为空、结构不符或 euiccChallenge 字段非法
     */
    public TLV.TlvNode getEuiccChallenge() {
        CardChannel channel = currentChannel();
        String responseData = executeStoreData("BF2E00", channel);
        return extractChallenge(responseData);
    }

    /**
     * Function (ES10b): GetEUICCInfo，请求 {@code EUICCInfo1}（标签 {@code BF20}）。
     *
     * <p>请求 ASN.1 为空：{@code BF2000}。</p>
     *
     * @return {@code EUICCInfo1} 的最外层节点；{@code value()} 为内容 hex，
     * {@code tlvVal()} 为以 {@code BF20} 开头的完整 DER TLV.
     * 例如 TlvNode[tag=BF20, value=8203020500A916041481370F5125D0B1D408D4C3B232E6D25E795BEBFBAA16041481370F5125D0B1D408D4C3B232E6D25E795BEBFB]。
     * 注意TlvNode的TLV数据才算是EUICCInfo1
     *
     */
    public TLV.TlvNode getEuiccInfo1() {
        return executeExpectingTag("BF2000", "BF20", "GetEUICCInfo1");
    }

    /**
     * 从 {@code EUICCInfo1} 中提取 {@code euiccCiPKIdListForVerification}（标签 {@code A9}）。
     *
     * <p><b>标准依据</b>：SGP.22 v3.1 定义 {@code EUICCInfo1 ::= [32] SEQUENCE {
     * eUICCProfileVersion [2] SEQUENCE { ... },
     * euiccCiPKIdListForVerification [9] SEQUENCE OF OCTET STRING OPTIONAL,
     * euiccCiPKIdListForSigning [10] SEQUENCE OF OCTET STRING OPTIONAL, ... }}。</p>
     *
     * <p>本方法先调用 {@link #getEuiccInfo1()} 获取最新的 {@code EUICCInfo1}，
     * 再从其同层字段中取出 {@code A9} 对应的值（一个 SEQUENCE），
     * 最后遍历其中每个 {@code OCTET STRING}（标签 {@code 04}）并包装为 {@link TLV.TlvNode}。</p>
     *
     * @return 每个 {@code OCTET STRING} 的 TLV 节点列表；
     * 若 eUICC 未配置该字段或 SEQUENCE 为空则返回 {@link Collections#emptyList()}.
     * 例如[TlvNode[tag=04, value=81370F5125D0B1D408D4C3B232E6D25E795BEBFB]]
     * @see #euiccCiPKIdListForSigning()
     */
    public List<TLV.TlvNode> euiccCiPKIdListForVerification() {
        TLV.TlvNode euiccInfo1 = this.getEuiccInfo1();
        TLV.TlvResult tlvResult = TLV.extractValsOnSameLevel(euiccInfo1.value(), "82", "A9", "AA");
        String euiccCiPKIdListForVerification = tlvResult.getVal("A9");
        if (StringUtils.isBlank(euiccCiPKIdListForVerification)) {
            return Collections.emptyList();
        }
        List<String> list = TLV.extractValsLoop("04", euiccCiPKIdListForVerification);
        if (null == list || list.isEmpty()) {
            return Collections.emptyList();
        }
        return list.stream().map(s -> new TLV.TlvNode("04", s)).collect(Collectors.toList());
    }

    /**
     * 从 {@code EUICCInfo1} 中提取 {@code euiccCiPKIdListForSigning}（标签 {@code AA}）。
     *
     * <p><b>标准依据</b>：SGP.22 v3.1 定义 {@code EUICCInfo1 ::= [32] SEQUENCE {
     * eUICCProfileVersion [2] SEQUENCE { ... },
     * euiccCiPKIdListForVerification [9] SEQUENCE OF OCTET STRING OPTIONAL,
     * euiccCiPKIdListForSigning [10] SEQUENCE OF OCTET STRING OPTIONAL, ... }}。</p>
     *
     * <p>本方法先调用 {@link #getEuiccInfo1()} 获取最新的 {@code EUICCInfo1}，
     * 再从其同层字段中取出 {@code AA} 对应的值（一个 SEQUENCE），
     * 最后遍历其中每个 {@code OCTET STRING}（标签 {@code 04}）并包装为 {@link TLV.TlvNode}。</p>
     *
     * @return 每个 {@code OCTET STRING} 的 TLV 节点列表；
     * 若 eUICC 未配置该字段或 SEQUENCE 为空则返回 {@link Collections#emptyList()}。
     * 例如[TlvNode[tag=04, value=81370F5125D0B1D408D4C3B232E6D25E795BEBFB]]
     * @see #euiccCiPKIdListForVerification()
     */
    public List<TLV.TlvNode> euiccCiPKIdListForSigning() {
        TLV.TlvNode euiccInfo1 = this.getEuiccInfo1();
        TLV.TlvResult tlvResult = TLV.extractValsOnSameLevel(euiccInfo1.value(), "82", "A9", "AA");
        String euiccCiPKIdListForSigning = tlvResult.getVal("AA");
        if (StringUtils.isBlank(euiccCiPKIdListForSigning)) {
            return Collections.emptyList();
        }
        List<String> list = TLV.extractValsLoop("04", euiccCiPKIdListForSigning);
        if (null == list || list.isEmpty()) {
            return Collections.emptyList();
        }
        return list.stream().map(s -> new TLV.TlvNode("04", s)).collect(Collectors.toList());
    }

    /**
     * Function (ES10b): GetEUICCInfo，请求 {@code EUICCInfo2}（标签 {@code BF22}）。
     *
     * <p>请求 ASN.1 为空：{@code BF2200}。</p>
     *
     * <p>SGP.22 中 {@code GetEUICCInfo2} 本身不要求认证，任何时刻均可调用。
     * 返回的 {@code EUICCInfo2} 是完整结构，包含 profileVersion、svn、
     * euiccFirmwareVer、extCardResource、uiccCapability、ts102241Version 等字段。</p>
     *
     * @return {@code EUICCInfo2} 的最外层节点；{@code value()} 为内容 hex，
     * {@code tlvVal()} 为以 {@code BF22} 开头的完整 DER TLV。
     * 例如TlvNode[tag=BF22, value=810302030182030205008303260618840D810105820400031080830223B58505007FB6F3C1860311020087030203008802029CA916041481370F5125D0B1D408D4C3B232E6D25E795BEBFBAA16041481370F5125D0B1D408D4C3B232E6D25E795BEBFB9902064004030201000C0D4B4E2D444E2D55502D30333237AF050403030301]。
     * 注意TlvNode的TLV数据才算是EUICCInfo2
     */
    public TLV.TlvNode getEuiccInfo2() {
        return executeExpectingTag("BF2200", "BF22", "GetEUICCInfo2");
    }

    /**
     * Function (ES10b): RetrieveNotificationsList。
     *
     * <p>请求不带 searchCriteria（空 SEQUENCE）：{@code BF2B00}。</p>
     *
     * <p><b>标准依据</b>：SGP.22 v3.1 明确定义 {@code searchCriteria} 为
     * {@code OPTIONAL} 字段，省略该字段时 eUICC SHALL 返回所有存储的通知。
     * 因此 {@code BF2B00} 是符合标准的请求。</p>
     *
     * <p>响应：{@code RetrieveNotificationsListResponse ::= [43] CHOICE {
     * notificationList PendingNotificationList,
     * notificationsListResultError INTEGER { undefinedError(127) }
     * }}。</p>
     *
     * @return {@code RetrieveNotificationsListResponse} 的最外层节点；{@code value()} 为内容 hex，
     * {@code tlvVal()} 为以 {@code BF2B} 开头的完整 DER TLV.
     * 例如TlvNode[tag=BF2B, value=A000]。
     * 注意：完整的TLV数据才是RetrieveNotificationsListResponse
     */
    public TLV.TlvNode retrieveNotificationsList() {
        return executeExpectingTag("BF2B00", "BF2B", "RetrieveNotificationsList");
    }


    /**
     * 从待处理通知的 DER TLV 十六进制串中提取通知序号 {@code seqNumber}。
     *
     * <p>支持两种封装形式：</p>
     * <ul>
     *     <li>以 {@code 30}（通用 SEQUENCE，即 {@code PendingNotificationList}）开头：
     *         按 {@code 30 -> BF2F(NotificationMetadata) -> 80([0] seqNumber)} 逐层提取。</li>
     *     <li>以 {@code BF37}（单条 {@code PendingNotification}）开头：
     *         按 {@code BF37 -> BF27 -> BF2F -> 80} 提取，其中 {@code BF27} 层先在同层定位
     *         {@code BF2F} 再取其内部 {@code 80}，避免把同层的其他 {@code [0]} 字段
     *         （如 transactionId）误当成 seqNumber。</li>
     * </ul>
     *
     * <p>提取到的值按十进制解析为 {@code Integer}；输入为空、格式不匹配或未命中对应路径时
     * 返回 {@code null}。</p>
     *
     * @param pendingNotificationHex 待解析的 DER TLV 十六进制串，大小写不敏感
     * @return 通知序号 {@code seqNumber}；无法解析时返回 {@code null}
     */
    public static Integer extractSeqNumbers(String pendingNotificationHex) {
        if (null == pendingNotificationHex || pendingNotificationHex.isEmpty()) {
            return null;
        }
        if (StringUtils.startsWithIgnoreCase(pendingNotificationHex, "30")) {
            // 路径：30(SEQUENCE) -> BF2F(NotificationMetadata) -> 80([0] seqNumber)
            TLV.TlvResult tlvResult = TLV.extractValsRecursive(pendingNotificationHex, "30", "BF2F", "80");
            if (null != tlvResult && StringUtils.isNotBlank(tlvResult.getVal())) {
                return Integer.parseInt(tlvResult.getVal());
            }
        } else if (StringUtils.startsWithIgnoreCase(pendingNotificationHex, "BF37")) {
            // 路径：BF37(PendingNotification) -> BF27 -> BF2F(NotificationMetadata) -> 80([0] seqNumber)
            // 在 BF27 层先定位 BF2F，再取其中的 80，避免误取同层其他 [0] 字段
            TLV.TlvResult tlvResult = TLV.extractValsRecursive(pendingNotificationHex, "BF37", "BF27");
            tlvResult = TLV.extractValsOnSameLevel(tlvResult.getVal("BF27"), "80", "BF2F");
            String val = TLV.extractVal("80", tlvResult.getVal("BF2F"));
            if (StringUtils.isNotBlank(val)) {
                return Integer.parseInt(val);
            }
        }

        return null;

    }

    /**
     * Function (ES10b): RemoveNotificationFromList。
     *
     * <p>请求：{@code NotificationSentRequest ::= [48] SEQUENCE { seqNumber [0] INTEGER }}，
     * 编码为 {@code BF30 Lc 80 Lx <DER INTEGER value>}。</p>
     *
     * <p>响应：{@code NotificationSentResponse ::= [48] SEQUENCE { deleteNotificationStatus INTEGER }}，
     * 取值为 0=ok、1=nothingToDelete、127=undefinedError。</p>
     *
     * @param seqNumber 要移除的通知序号，必须为非负数
     * @return {@code deleteNotificationStatus}
     */
    public int removeNotificationFromList(int seqNumber) {
        if (seqNumber < 0) {
            throw new UncheckedException("seqNumber 不能为负数");
        }
        String seqNumberHex = encodeDerInteger(seqNumber);
        String inner = TAG_CTX_0 + toLengthHex(seqNumberHex.length() / 2) + seqNumberHex;
        String requestData = "BF30" + toLengthHex(inner.length() / 2) + inner;
        CardChannel channel = currentChannel();
        String responseData = executeStoreData(requestData, channel);
        return parseIntegerStatus(responseData, "BF30", "RemoveNotificationFromList");
    }

    // ==================== ES10c ====================

    /**
     * Function (ES10c): eUICCMemoryReset，使用默认的 SGP.22 v3.1 标签（{@code BF64}）。
     *
     * <p>等价于 {@code euiccMemoryReset(..., EuiccSpecVersion.V3_1)}；
     * 目标 eUICC 为 v2.x 时请调用带版本参数的重载。</p>
     *
     * @param deleteOperationalProfiles     是否删除 Operational Profile（bit 0）
     * @param deleteFieldLoadedTestProfiles 是否删除 Field Loaded Test Profile（bit 1）
     * @param resetDefaultSmdpAddress       是否重置 Default SM-DP+ 地址（bit 2）
     * @return {@code resetResult}（0=ok，1=nothingToDelete，5=catBusy，104=ecallActive，127=undefinedError）
     * @see #euiccMemoryReset(boolean, boolean, boolean, EuiccSpecVersion)
     */
    public int euiccMemoryReset(boolean deleteOperationalProfiles, boolean deleteFieldLoadedTestProfiles, boolean resetDefaultSmdpAddress) {
        return euiccMemoryReset(deleteOperationalProfiles, deleteFieldLoadedTestProfiles, resetDefaultSmdpAddress, EuiccSpecVersion.V3_1);
    }

    /**
     * Function (ES10c): eUICCMemoryReset，按显式 eUICC 规范版本选择标签与 BIT STRING 位数。
     *
     * <p><b>版本差异</b>：</p>
     * <ul>
     *     <li>{@link EuiccSpecVersion#V2_X}：{@code EuiccMemoryResetRequest ::= [52] SEQUENCE}
     *     即 {@code BF34}，resetOptions 定义 3 个位（unused bits = 5）；</li>
     *     <li>{@link EuiccSpecVersion#V3_1}：{@code EuiccMemoryResetRequest ::= [100] SEQUENCE}
     *     即 {@code BF64}，resetOptions 定义 7 个位（unused bits = 1）。</li>
     * </ul>
     *
     * <p><b>调用方注意</b>：v3.1 的标签与位定义未能从公开渠道核实，使用
     * {@link EuiccSpecVersion#V3_1} 前请对照手头的 SGP.22 v3.1 原文确认。本工具类不做
     * 自动版本探测，避免依据未经确认的 svn 规则发送错误标签。</p>
     *
     * <p>本方法仅暴露 bit 0~2 三个与兼容性最相关的标志，其余位在构造时置为 0。</p>
     *
     * @param deleteOperationalProfiles     是否删除 Operational Profile（bit 0）
     * @param deleteFieldLoadedTestProfiles 是否删除 Field Loaded Test Profile（bit 1）
     * @param resetDefaultSmdpAddress       是否重置 Default SM-DP+ 地址（bit 2）
     * @param version                       eUICC 规范版本，不能为 {@code null}
     * @return {@code resetResult}（0=ok，1=nothingToDelete，5=catBusy，104=ecallActive，127=undefinedError）
     * @throws UncheckedException 版本为 {@code null}、命令执行失败或响应结构不符
     */
    public int euiccMemoryReset(boolean deleteOperationalProfiles, boolean deleteFieldLoadedTestProfiles, boolean resetDefaultSmdpAddress, EuiccSpecVersion version) {
        if (null == version) {
            throw new UncheckedException("eUICC 规范版本不能为空");
        }
        int bitData = 0;
        if (deleteOperationalProfiles) {
            bitData |= 0x80; // bit 0 -> 最高位
        }
        if (deleteFieldLoadedTestProfiles) {
            bitData |= 0x40; // bit 1
        }
        if (resetDefaultSmdpAddress) {
            bitData |= 0x20; // bit 2
        }
        // v2.x 定义 3 个位（unused bits = 5），v3.1 定义 7 个位（unused bits = 1）
        int unusedBits = version == EuiccSpecVersion.V3_1 ? 1 : 5;
        String tag = version == EuiccSpecVersion.V3_1 ? "BF64" : "BF34";
        String bitStringHex = String.format("%02X%02X", unusedBits, bitData);
        // resetOptions 是上下文标签 [2] BIT STRING（primitive），tag = 0x82
        String resetOptionsTlv = "82" + toLengthHex(bitStringHex.length() / 2) + bitStringHex;
        String requestData = tag + toLengthHex(resetOptionsTlv.length() / 2) + resetOptionsTlv;
        CardChannel channel = currentChannel();
        String responseData = executeStoreData(requestData, channel);
        return parseIntegerStatus(responseData, tag, "eUICCMemoryReset");
    }

    /**
     * Function (ES10b): GetRAT。
     *
     * <p>请求 ASN.1 为空，标签 {@code BF43}：{@code BF4300}。</p>
     *
     * @return {@code GetRatResponse} 的最外层节点；{@code value()} 为内容 hex，
     * {@code tlvVal()} 为以 {@code BF43} 开头的完整 DER TLV.
     * 例如TlvNode[tag=BF43, value=A016301480020560A10B30098003EEEEEE81008200820100]。
     * 注意：完整的TLV数据才是GetRatResponse
     */
    public TLV.TlvNode getRat() {
        return executeExpectingTag("BF4300", "BF43", "GetRAT");
    }

    /**
     * Function (ES10c): GetEID。
     *
     * <p>请求 {@code GetEuiccDataRequest ::= [62] SEQUENCE { tagList [APPLICATION 28] Octet1 }}，
     * 编码为 {@code BF3E035C015A}。</p>
     *
     * <p>响应 {@code GetEuiccDataResponse ::= [62] SEQUENCE { eidValue [APPLICATION 26] Octet16 }}，
     * EID 字段标签为 {@code 5A}，长度为 16 字节（32 个 hex 字符）。</p>
     *
     * <p><b>失败语义</b>：与 {@link SmartCard#getEid()} 保持一致，获取或解析失败时记录 ERROR
     * 并返回 {@code null}，不抛出异常。</p>
     *
     * @return EID 的 {@code 5A} 节点；{@code value()} 为 32 个 hex 字符的 EID，
     * {@code tlvVal()} 为完整 EID TLV；获取或解析失败返回 {@code null}.
     * 例如 TlvNode[tag=5A,value=89044045930000000000002273033000]
     */
    public TLV.TlvNode getEid() {
        try {
            CardChannel channel = currentChannel();
            String responseData = executeStoreData("BF3E035C015A", channel);
            return extractEid(responseData);
        } catch (UncheckedException e) {
            log.error("获取 EID 失败", e);
            return null;
        }
    }

    // ==================== 内部执行 ====================

    /**
     * 将 ES10 请求数据包装为 STORE DATA APDU，在当前通道上发送，返回响应数据（不含 SW）。
     *
     * @param requestDataHex ASN.1 DER 请求数据（hex，不含 APDU 头）
     * @param channel        当前逻辑通道
     * @return 响应数据字段（hex）
     */
    private String executeStoreData(String requestDataHex, CardChannel channel) {
        int channelNumber;
        try {
            channelNumber = channel.getChannelNumber();
        } catch (IllegalStateException e) {
            throw new UncheckedException("逻辑通道已失效，无法获取通道号以发送 ES10 命令", e);
        }

        int cla = adjustClaForChannel(BASE_STORE_DATA_CLA, channelNumber);
        int lc = requestDataHex.length() / 2;
        if (lc > 255) {
            throw new UncheckedException("ES10 请求数据长度超过单字节 Lc 上限(255): " + lc);
        }

        String apdu = String.format("%02X%02X%02X%02X%02X%s", cla, STORE_DATA_INS, STORE_DATA_P1, STORE_DATA_P2, lc, requestDataHex);

        SmartCard.ApduResult result = this.smartCard.transmitInChannel(channel, apdu, true);
        if (!result.isSuccess()) {
            if (SW_APP_NOT_SELECTED.equalsIgnoreCase(result.swHex())) {
                // 6A82 通常表示 ISD-R 已不在当前通道，复位标记后下次调用会重新 SELECT
                this.smartCard.resetIsrSelection();
            }
            throw new UncheckedException("ES10 命令执行失败，SW=" + result.swHex() + "，请求=" + requestDataHex + "，响应=" + result.getData());
        }
        String data = result.getData();
        return null == data ? "" : data;
    }

    /**
     * 执行 ES10 请求并校验响应最外层 tag，适用于“直接返回最外层 TLV 节点”的方法。
     *
     * <p>响应无法解析或最外层 tag 与预期不符时抛出 {@link UncheckedException}，
     * 避免把错误结构当作业务数据交给调用方。</p>
     *
     * @param requestDataHex ASN.1 DER 请求数据（hex）
     * @param expectedTag    期望的响应最外层 tag（如 {@code BF22}）
     * @param opName         操作名称（用于错误信息）
     * @return 校验通过的最外层 TLV 节点
     */
    private TLV.TlvNode executeExpectingTag(String requestDataHex, String expectedTag, String opName) {
        CardChannel channel = currentChannel();
        String responseData = executeStoreData(requestDataHex, channel);
        TLV.TlvResult top = TLV.parseTopLevelTlv(responseData);
        if (!top.isSuccess() || top.nodes().isEmpty()) {
            throw new UncheckedException(opName + " 响应 TLV 解析失败: " + responseData);
        }
        TLV.TlvNode root = top.nodes().get(0);
        if (!expectedTag.equalsIgnoreCase(root.tag())) {
            throw new UncheckedException(opName + " 响应标签不是 " + expectedTag + ": " + root.tag());
        }
        return root;
    }

    /**
     * 按 ISO/IEC 7816-4 规则根据通道号调整 CLA。
     */
    private static int adjustClaForChannel(int baseCla, int channelNumber) {
        if (channelNumber < 0 || channelNumber > 19) {
            return baseCla;
        }
        if (channelNumber <= 3) {
            return (baseCla & 0xF0) | channelNumber;
        }
        return (baseCla & 0xB0) | 0x40 | (channelNumber - 4);
    }

    // ==================== 解析辅助 ====================

    /**
     * 解析 {@code EuiccConfiguredAddressesResponse}。
     *
     * <p>按 SGP.22，字段为 DER {@code UTF8String}（tag {@code 0C}）。
     * defaultDpAddress 是 OPTIONAL 且在 rootDsAddress 之前，故按顺序收集：</p>
     * <ul>
     *     <li>2 个：第一个为 defaultDpAddress，第二个为 rootDsAddress；</li>
     *     <li>1 个：为 rootDsAddress（defaultDpAddress 未配置）。</li>
     * </ul>
     */
    private EuiccConfiguredAddresses parseConfiguredAddresses(String responseData) {
        if (null == responseData || responseData.isEmpty()) {
            throw new UncheckedException("GetEuiccConfiguredAddresses 响应为空");
        }
        TLV.TlvResult top = TLV.parseTopLevelTlv(responseData);
        if (!top.isSuccess() || top.nodes().isEmpty()) {
            throw new UncheckedException("GetEuiccConfiguredAddresses 响应 TLV 解析失败: " + responseData);
        }
        TLV.TlvNode root = top.nodes().get(0);
        if (!"BF3C".equalsIgnoreCase(root.tag())) {
            throw new UncheckedException("GetEuiccConfiguredAddresses 响应标签不是 BF3C: " + root.tag());
        }
        TLV.TlvResult tlvResult = TLV.extractValsOnSameLevel(root.value(), "80", "81");
        String defaultDpAddressHex = tlvResult.getVal("80");
        String rootDsAddressHex = tlvResult.getVal("81");
        String defaultDpAddress = StringUtils.isBlank(defaultDpAddressHex) ? null : Hex.hexToUtf8(defaultDpAddressHex);
        String rootDsAddress = StringUtils.isBlank(rootDsAddressHex) ? null : Hex.hexToUtf8(rootDsAddressHex);
        return new EuiccConfiguredAddresses(defaultDpAddress, defaultDpAddressHex, rootDsAddress, rootDsAddressHex, root);
    }

    /**
     * 解析 {@code GetEUICCChallengeResponse} 中的 euiccChallenge。
     *
     * <p>响应无法解析、最外层标签不是 {@code BF2E}，或首个子节点不是 OCTET STRING（{@code 04}）
     * 时抛出 {@link UncheckedException}。错误的 challenge 若继续参与认证会导致难以排查的下游失败，
     * 因此不再回退返回原始响应。</p>
     *
     * @return euiccChallenge 的 OCTET STRING 节点
     */
    private TLV.TlvNode extractChallenge(String responseData) {
        if (null == responseData || responseData.isEmpty()) {
            throw new UncheckedException("GetEUICCChallenge 响应为空");
        }
        TLV.TlvResult top = TLV.parseTopLevelTlv(responseData);
        if (!top.isSuccess() || top.nodes().isEmpty()) {
            throw new UncheckedException("GetEUICCChallenge 响应 TLV 解析失败: " + responseData);
        }
        TLV.TlvNode root = top.nodes().get(0);
        if (!"BF2E".equalsIgnoreCase(root.tag())) {
            throw new UncheckedException("GetEUICCChallenge 响应标签不是 BF2E: " + root.tag());
        }
        TLV.TlvResult children = root.children();
        if (!children.isSuccess() || children.nodes().isEmpty()) {
            throw new UncheckedException("GetEUICCChallenge 响应缺少 euiccChallenge 字段: " + responseData);
        }
        TLV.TlvNode challengeNode = children.nodes().get(0);
        return challengeNode;
    }

    /**
     * 解析形如 {@code <outerTag> SEQUENCE { result INTEGER }} 的响应，返回 INTEGER 值。
     *
     * @param responseData 原始 hex 响应
     * @param expectedTag  期望的外层 tag（如 {@code BF30}、{@code BF64}）
     * @param opName       操作名称（用于错误信息）
     */
    private int parseIntegerStatus(String responseData, String expectedTag, String opName) {
        if (null == responseData || responseData.isEmpty()) {
            throw new UncheckedException(opName + " 响应为空");
        }
        TLV.TlvResult top = TLV.parseTopLevelTlv(responseData);
        if (!top.isSuccess() || top.nodes().isEmpty()) {
            throw new UncheckedException(opName + " 响应 TLV 解析失败: " + responseData);
        }
        TLV.TlvNode root = top.nodes().get(0);
        if (!expectedTag.equalsIgnoreCase(root.tag())) {
            throw new UncheckedException(opName + " 响应标签不是 " + expectedTag + ": " + root.tag());
        }
        TLV.TlvResult children = root.children();
        if (!children.isSuccess() || children.nodes().isEmpty()) {
            throw new UncheckedException(opName + " 响应缺少状态字段");
        }
        TLV.TlvNode statusNode = children.nodes().get(0);
        if (!TAG_INTEGER.equalsIgnoreCase(statusNode.tag())) {
            throw new UncheckedException(opName + " 响应状态字段不是 INTEGER: " + statusNode.tag());
        }
        return parseDerInteger(statusNode.value());
    }

    /**
     * 解析 {@code GetEuiccDataResponse} 中的 EID。
     *
     * <p>EID 字段标签为 {@code 5A}（APPLICATION 26）。响应结构不符、最外层标签不是 {@code BF3E}
     * 或找不到 {@code 5A} 时抛出 {@link UncheckedException}，不回退到原始响应或任意子节点，
     * 避免把错误结构当作 EID 交给调用方。</p>
     *
     * @return EID 的 {@code 5A} 节点
     */
    private TLV.TlvNode extractEid(String responseData) {
        if (null == responseData || responseData.isEmpty()) {
            throw new UncheckedException("GetEID 响应为空");
        }
        TLV.TlvResult top = TLV.parseTopLevelTlv(responseData);
        if (!top.isSuccess() || top.nodes().isEmpty()) {
            throw new UncheckedException("GetEID 响应 TLV 解析失败: " + responseData);
        }
        TLV.TlvNode root = top.nodes().get(0);
        if (!"BF3E".equalsIgnoreCase(root.tag())) {
            throw new UncheckedException("GetEID 响应标签不是 BF3E: " + root.tag());
        }
        TLV.TlvResult children = root.children();
        if (!children.isSuccess()) {
            throw new UncheckedException("GetEID 响应子 TLV 解析失败: " + responseData);
        }
        for (TLV.TlvNode node : children.nodes()) {
            if (TAG_EID.equalsIgnoreCase(node.tag())) {
                return node;
            }
        }
        throw new UncheckedException("GetEID 响应未包含 5A 标签: " + responseData);
    }

    // ==================== seqNumber 递归收集 ====================

    /**
     * 从 {@code NotificationMetadata}（{@code BF2F}）的直接子节点中提取 seqNumber。
     *
     * <p>只对构造类型节点递归，避免把签名、transactionId 等原始字节误当作 TLV；
     * 命中 metadata 后不再继续下钻，防止收集 metadata 内部的其他 {@code [0]} 字段。</p>
     */
    private static void collectSeqNumbersRecursive(TLV.TlvNode node, List<Integer> result) {
        if (null == node) {
            return;
        }
        if (TAG_NOTIFICATION_METADATA.equalsIgnoreCase(node.tag())) {
            TLV.TlvResult children = node.children();
            if (children.isSuccess()) {
                for (TLV.TlvNode child : children.nodes()) {
                    if (!TAG_CTX_0.equalsIgnoreCase(child.tag())) {
                        continue;
                    }
                    try {
                        result.add(parseDerInteger(child.value()));
                    } catch (RuntimeException e) {
                        log.warn("NotificationMetadata 中的 seqNumber 无法解析，已跳过: {}", child.value());
                    }
                }
            }
            return;
        }
        if (!node.isConstructed()) {
            return;
        }
        TLV.TlvResult children = node.children();
        if (children.isSuccess()) {
            for (TLV.TlvNode child : children.nodes()) {
                collectSeqNumbersRecursive(child, result);
            }
        }
    }

    // ==================== DER 编解码辅助 ====================

    /**
     * 将非负整数编码为 DER INTEGER 的 value 部分（不含 tag 和 length）。
     */
    private static String encodeDerInteger(int value) {
        if (value == 0) {
            return "00";
        }
        if (value < 0) {
            throw new UncheckedException("DER INTEGER 编码不支持负数: " + value);
        }
        int byteCount = (32 - Integer.numberOfLeadingZeros(value) + 7) / 8;
        byte[] bytes = new byte[byteCount];
        for (int i = byteCount - 1; i >= 0; i--) {
            bytes[i] = (byte) (value & 0xFF);
            value >>>= 8;
        }
        if ((bytes[0] & 0x80) != 0) {
            byte[] padded = new byte[bytes.length + 1];
            padded[0] = 0x00;
            System.arraycopy(bytes, 0, padded, 1, bytes.length);
            bytes = padded;
        }
        return Hex.bytesToHex(bytes);
    }

    /**
     * 解析 DER INTEGER 的 value 部分（不含 tag 和 length）为 {@code int}。
     *
     * <p>ES10 中的 INTEGER（状态码、seqNumber 等）均为非负值，本方法按无符号大端解析，
     * 并跳过 DER 为保持正数而添加的前导 {@code 00}。非规范编码（如 128 编码为 {@code 80}）
     * 也能得到正确结果。输入非法或超出 int 范围时抛出 {@link UncheckedException}，
     * 不做静默截断。</p>
     *
     * @param valueHex INTEGER 的 value 部分（hex）
     * @return 解析出的非负整数
     * @throws UncheckedException 输入不是合法十六进制或数值超出 int 范围
     */
    private static int parseDerInteger(String valueHex) {
        if (null == valueHex || valueHex.isEmpty()) {
            return 0;
        }
        String normalized = valueHex.trim();
        if (!Hex.isHex(normalized) || normalized.length() % 2 != 0) {
            throw new UncheckedException("非法的 DER INTEGER 编码: " + valueHex);
        }
        // 去掉 DER 为保证最高位为正而添加的前导 00
        while (normalized.length() > 2 && normalized.startsWith("00")) {
            normalized = normalized.substring(2);
        }
        if (normalized.length() > 8) {
            throw new UncheckedException("DER INTEGER 超出 int 表示范围: " + valueHex);
        }
        long value = Long.parseLong(normalized, 16);
        if (value > Integer.MAX_VALUE) {
            throw new UncheckedException("DER INTEGER 超出 int 表示范围: " + valueHex);
        }
        return (int) value;
    }

    /**
     * 将长度编码为 DER 长度字段（短格式或长格式）。
     */
    private static String toLengthHex(int length) {
        if (length < 0x80) {
            return String.format("%02X", length);
        }
        int byteCount = 0;
        int temp = length;
        while (temp > 0) {
            byteCount++;
            temp >>>= 8;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%02X", 0x80 | byteCount));
        for (int i = byteCount - 1; i >= 0; i--) {
            sb.append(String.format("%02X", (length >> (8 * i)) & 0xFF));
        }
        return sb.toString();
    }


    // ==================== 结果对象 ====================

    /**
     * eUICC 遵循的 SGP.22 规范版本，用于选择存在版本差异的 ASN.1 标签。
     *
     * <p>目前仅影响 {@link #euiccMemoryReset(boolean, boolean, boolean, EuiccSpecVersion)}。</p>
     */
    public enum EuiccSpecVersion {
        /**
         * SGP.22 v2.x：eUICCMemoryReset 使用 {@code BF34}，resetOptions 定义 3 个位。
         */
        V2_X,
        /**
         * SGP.22 v3.1：eUICCMemoryReset 使用 {@code BF64}，resetOptions 定义 7 个位。
         */
        V3_1
    }

    /**
     * {@code GetEuiccConfiguredAddresses} 的结果。
     */
    @Getter
    @ToString
    @AllArgsConstructor
    public static class EuiccConfiguredAddresses {
        /**
         * Default SM-DP+ 地址（FQDN）；未配置时为 {@code null}。
         */
        private final String defaultDpAddress;

        private final String defaultDpAddressHex;

        /**
         * Root SM-DS 地址（FQDN）。
         */
        private final String rootDsAddress;

        private final String rootDsAddressHex;

        /**
         * 原始 {@code EuiccConfiguredAddressesResponse} 的 {@code BF3C} 最外层节点。
         * {@code tlvVal()} 返回包含标签、长度和值的完整 TLV。
         */
        private final TLV.TlvNode tlvNode;


    }
}