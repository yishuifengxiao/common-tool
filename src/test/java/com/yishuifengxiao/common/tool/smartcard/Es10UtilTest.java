package com.yishuifengxiao.common.tool.smartcard;

import com.yishuifengxiao.common.tool.exception.UncheckedException;
import com.yishuifengxiao.common.tool.lang.Hex;
import com.yishuifengxiao.common.tool.lang.TLV;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import javax.smartcardio.Card;
import javax.smartcardio.CardChannel;
import javax.smartcardio.CardException;
import javax.smartcardio.CommandAPDU;
import javax.smartcardio.ResponseAPDU;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Es10Util 单元测试类。
 *
 * <p>通过向 {@link SmartCard} 注入模拟 {@link CardChannel}，覆盖 ES10 请求 APDU 构造、
 * 响应解析、通知序号提取以及异常与边界场景，不依赖真实读卡器。</p>
 *
 * @author yishui
 * @version 1.0.0
 * @date 2026/11/29
 */
public class Es10UtilTest {

    /**
     * 模拟通道默认通道号
     */
    private static final int DEFAULT_CHANNEL_NUMBER = 1;

    /**
     * 含 transactionId [0] 与 NotificationMetadata(BF2F, seqNumber=5) 的通知响应。
     */
    private static final String NOTIFICATION_WITH_TRANSACTION_ID =
            "BF2B0F" + "BF370C" + "A00A" + "80020A0B" + "BF2F03800105";

    /**
     * 逻辑通道 1 上选择 ISD-R 的 SELECT APDU。
     */
    private static final String SELECT_ISR_COMMAND =
            "01A4040010A0000005591010FFFFFFFF8900000100";

    private CardChannel channel;

    private Es10Util es10Util;

    @Before
    public void setUp() {
        Card card = mock(Card.class);
        channel = mock(CardChannel.class);
        when(channel.getCard()).thenReturn(card);
        when(channel.getChannelNumber()).thenReturn(DEFAULT_CHANNEL_NUMBER);
        es10Util = new Es10Util(new SmartCard(false, channel));
    }

    // ==================== 请求构造与响应解析 ====================

    /**
     * GetEuiccConfiguredAddresses：请求 APDU 正确，且按顺序解析两个地址。
     */
    @Test
    public void testGetEuiccConfiguredAddresses_BuildsRequestAndParsesAddresses() throws Exception {
        respond("9000",
                "BF3C20"
                + "0C0E64702E6578616D706C652E636F6D"
                + "0C0E64732E6578616D706C652E636F6D"
                + "9000");

        Es10Util.EuiccConfiguredAddresses addresses = es10Util.getEuiccConfiguredAddresses();

        assertEquals("dp.example.com", addresses.getDefaultDpAddress());
        assertEquals("ds.example.com", addresses.getRootDsAddress());
        assertEquals(Arrays.asList(SELECT_ISR_COMMAND, "81E2910003BF3C00"), captureCommands());
    }

    /**
     * GetEuiccConfiguredAddresses：空 defaultDpAddress 应按未配置处理为 null。
     */
    @Test
    public void testGetEuiccConfiguredAddresses_EmptyDefaultAddress() throws Exception {
        respond("9000", "BF3C12" + "0C00" + "0C0E64732E6578616D706C652E636F6D" + "9000");

        Es10Util.EuiccConfiguredAddresses addresses = es10Util.getEuiccConfiguredAddresses();

        assertNull(addresses.getDefaultDpAddress());
        assertEquals("ds.example.com", addresses.getRootDsAddress());
    }

    /**
     * GetEuiccChallenge：解析 OCTET STRING 中的 challenge，请求 APDU 正确。
     */
    @Test
    public void testGetEuiccChallenge_ParsesOctetString() throws Exception {
        String challenge = "0123456789ABCDEF0123456789ABCDEF";
        respond("9000", "BF2E12" + "0410" + challenge + "9000");

        TLV.TlvNode challengeNode = es10Util.getEuiccChallenge();
        assertEquals("04", challengeNode.tag());
        assertEquals(challenge, challengeNode.value());
        assertEquals("0410" + challenge, challengeNode.tlvVal());
        assertEquals(Arrays.asList(SELECT_ISR_COMMAND, "81E2910003BF2E00"), captureCommands());
    }

    /**
     * GetEID：解析 5A 标签，请求 APDU 正确。
     */
    @Test
    public void testGetEid_ParsesApplicationTag() throws Exception {
        String eid = "F4904A00000000000000000000000011";
        respond("9000", "BF3E12" + "5A10" + eid + "9000");

        TLV.TlvNode eidNode = es10Util.getEid();
        assertEquals("5A", eidNode.tag());
        assertEquals(eid, eidNode.value());
        assertEquals("5A10" + eid, eidNode.tlvVal());
        assertEquals(Arrays.asList(SELECT_ISR_COMMAND, "81E2910006BF3E035C015A"),
                captureCommands());
    }

    /**
     * GetEUICCInfo1/2 与 GetRAT：校验最外层标签并返回完整 TLV。
     */
    @Test
    public void testRawResponses_ValidatesOuterTag() throws Exception {
        respond("9000", "BF2003800101" + "9000");
        assertEquals("BF2003800101", es10Util.getEuiccInfo1().tlvVal());

        respond("BF2203800101" + "9000");
        assertEquals("BF2203800101", es10Util.getEuiccInfo2().tlvVal());

        respond("BF4303800101" + "9000");
        assertEquals("BF4303800101", es10Util.getRat().tlvVal());
    }

    /**
     * 最外层标签与预期不一致时应抛出 UncheckedException。
     */
    @Test(expected = UncheckedException.class)
    public void testGetEuiccInfo2_RejectsUnexpectedTag() throws Exception {
        respond("9000", "BF2003800101" + "9000");
        es10Util.getEuiccInfo2();
    }

    /**
     * RetrieveNotificationsList：返回原始 TLV，并可提取其中的 seqNumber。
     */
    @Test
    public void testRetrieveNotificationsList_ReturnsRawData() throws Exception {
        String response = NOTIFICATION_WITH_TRANSACTION_ID;
        respond("9000", response + "9000");

        TLV.TlvNode responseNode = es10Util.retrieveNotificationsList();
        assertEquals(response, responseNode.tlvVal());
        assertEquals(Collections.singletonList(5), Es10Util.extractSeqNumbers(responseNode.value()));
        assertEquals(Arrays.asList(SELECT_ISR_COMMAND, "81E2910003BF2B00"), captureCommands());
    }

    // ==================== 命令编码 ====================

    /**
     * RemoveNotificationFromList：seqNumber 按 DER INTEGER 编码，包含前导 00。
     */
    @Test
    public void testRemoveNotificationFromList_EncodesDerInteger() throws Exception {
        respond("9000", "BF3003020100" + "9000");
        assertEquals(0, es10Util.removeNotificationFromList(5));
        assertEquals(Arrays.asList(SELECT_ISR_COMMAND, "81E2910006BF3003800105"),
                captureCommands());

        resetChannel();
        respond("9000", "BF3003020100" + "9000");
        assertEquals(0, es10Util.removeNotificationFromList(128));
        assertEquals(Arrays.asList(SELECT_ISR_COMMAND, "81E2910007BF300480020080"),
                captureCommands());

        resetChannel();
        respond("9000", "BF3003020100" + "9000");
        assertEquals(0, es10Util.removeNotificationFromList(0));
        assertEquals(Arrays.asList(SELECT_ISR_COMMAND, "81E2910006BF3003800100"),
                captureCommands());
    }

    /**
     * RemoveNotificationFromList：负数 seqNumber 在发送前即被拒绝。
     */
    @Test
    public void testRemoveNotificationFromList_RejectsNegative() throws Exception {
        try {
            es10Util.removeNotificationFromList(-1);
            fail("负数 seqNumber 应抛出 UncheckedException");
        } catch (UncheckedException e) {
            assertTrue(e.getMessage().contains("负数"));
        }
        verify(channel, never()).transmit(any(CommandAPDU.class));
    }

    /**
     * eUICCMemoryReset：BIT STRING 编码与 v3.1 标签正确，返回 resetResult。
     */
    @Test
    public void testEuiccMemoryReset_EncodesBitString() throws Exception {
        respond("9000", "BF6403020100" + "9000");
        assertEquals(0, es10Util.euiccMemoryReset(true, false, false));
        assertEquals(Arrays.asList(SELECT_ISR_COMMAND, "81E2910007BF640482020180"),
                captureCommands());

        resetChannel();
        respond("9000", "BF640302017F" + "9000");
        assertEquals(127, es10Util.euiccMemoryReset(true, true, true));
        assertEquals(Arrays.asList(SELECT_ISR_COMMAND, "81E2910007BF6404820201E0"),
                captureCommands());
    }

    /**
     * CLA 应按逻辑通道号重写：通道 0 → 0x80，通道 5 → 0xC1。
     */
    @Test
    public void testExecuteStoreData_AdjustsClaForChannel() throws Exception {
        Es10Util channelZero = utilForChannel(0);
        respond("9000", "BF2203800101" + "9000");
        channelZero.getEuiccInfo2();
        assertEquals(Arrays.asList(
                "00A4040010A0000005591010FFFFFFFF8900000100",
                "80E2910003BF2200"), captureCommands());

        resetChannel();
        Es10Util channelFive = utilForChannel(5);
        respond("9000", "BF2203800101" + "9000");
        channelFive.getEuiccInfo2();
        assertEquals(Arrays.asList(
                "41A4040010A0000005591010FFFFFFFF8900000100",
                "C1E2910003BF2200"), captureCommands());
    }

    /**
     * 卡片返回失败状态字时抛出 UncheckedException，并携带 SW。
     */
    @Test
    public void testExecuteStoreData_ThrowsOnFailureSw() throws Exception {
        respond("9000", "6A88");
        try {
            es10Util.getEuiccInfo2();
            fail("失败状态字应抛出 UncheckedException");
        } catch (UncheckedException e) {
            assertTrue(e.getMessage().contains("6A88"));
        }
    }

    /**
     * 同一通道连续执行 ES10 操作时，SELECT_ISR 只发送一次。
     */
    @Test
    public void testEs10Operations_AutoSelectIsrOnlyOncePerChannel() throws Exception {
        respond("9000", "BF2203800101" + "9000", "BF2203800101" + "9000");

        assertEquals("BF2203800101", es10Util.getEuiccInfo2().tlvVal());
        assertEquals("BF2203800101", es10Util.getEuiccInfo2().tlvVal());

        assertEquals(Arrays.asList(SELECT_ISR_COMMAND,
                "81E2910003BF2200",
                "81E2910003BF2200"), captureCommands());
    }

    /**
     * ES10 STORE DATA 返回 91xx 且 FETCH 为完整 D0 时，应发送 8014，且 D0 不污染业务数据。
     */
    @Test
    public void testGetEuiccInfo2_91WithProactiveCommandSendsTerminalResponse() throws Exception {
        respond("9000",
                "BF2203800101" + "9110",
                "D00D8103010500820281829902090A" + "9000",
                "9000");

        assertEquals("BF2203800101", es10Util.getEuiccInfo2().tlvVal());
        assertEquals(Arrays.asList(
                SELECT_ISR_COMMAND,
                "81E2910003BF2200",
                "8112000010",
                "811400000C810301050082028281830100"), captureCommands());
    }

    /**
     * GetEuiccChallenge 响应结构非法时应抛异常，不能把原始响应当作 challenge 返回。
     */
    @Test
    public void testGetEuiccChallenge_ThrowsOnInvalidStructure() throws Exception {
        respond("9000", "BF2003800101" + "9000");
        try {
            es10Util.getEuiccChallenge();
            fail("非法 challenge 响应应抛出 UncheckedException");
        } catch (UncheckedException e) {
            assertTrue(e.getMessage().contains("BF2E"));
        }
    }

    /**
     * GetEID 响应结构非法时返回 null，与 SmartCard.getEid() 的失败语义一致。
     */
    @Test
    public void testGetEid_ReturnsNullOnInvalidStructure() throws Exception {
        respond("9000", "BF2003800101" + "9000");
        assertNull(es10Util.getEid());
    }

    /**
     * STORE DATA 返回 6A82 时复位 ISD-R 选择标记，下一次操作重新 SELECT。
     */
    @Test
    public void testExecuteStoreData_ResetsIsrSelectionOn6A82() throws Exception {
        respond("9000", "6A82", "9000", "BF2203800101" + "9000");
        try {
            es10Util.getEuiccInfo2();
            fail("6A82 应抛出 UncheckedException");
        } catch (UncheckedException e) {
            assertTrue(e.getMessage().contains("6A82"));
        }

        assertEquals("BF2203800101", es10Util.getEuiccInfo2().tlvVal());
        assertEquals(Arrays.asList(
                SELECT_ISR_COMMAND, "81E2910003BF2200",
                SELECT_ISR_COMMAND, "81E2910003BF2200"), captureCommands());
    }

    /**
     * eUICCMemoryReset 显式指定 v2.x 版本时使用 BF34 与 3 位 BIT STRING。
     */
    @Test
    public void testEuiccMemoryReset_V2xUsesBf34AndThreeBits() throws Exception {
        respond("9000", "BF3403020100" + "9000");
        assertEquals(0, es10Util.euiccMemoryReset(true, false, false,
                Es10Util.EuiccSpecVersion.V2_X));
        assertEquals(Arrays.asList(SELECT_ISR_COMMAND, "81E2910007BF340482020580"),
                captureCommands());
    }

    // ==================== seqNumber 提取 ====================

    /**
     * 通知体内的 transactionId（[0] OCTET STRING）不得被当成 seqNumber。
     */
    @Test
    public void testExtractSeqNumbers_IgnoresNonSeqNumberZeroTag() {
        assertEquals(Collections.singletonList(5),
                Es10Util.extractSeqNumbers(NOTIFICATION_WITH_TRANSACTION_ID));
    }

    /**
     * 签名等原始字节中偶然出现的 80 模式不得被当成 seqNumber。
     */
    @Test
    public void testExtractSeqNumbers_IgnoresOpaqueBytes() {
        String response = "BF2B10" + "BF370D" + "A00B" + "BF2F03800109" + "0403800107";
        assertEquals(Collections.singletonList(9), Es10Util.extractSeqNumbers(response));
    }

    /**
     * 非规范的 128 编码（80）与规范编码（0080）都应解析为 128。
     */
    @Test
    public void testExtractSeqNumbers_ParsesUnsignedInteger() {
        assertEquals(Collections.singletonList(128),
                Es10Util.extractSeqNumbers("BF2B06BF2F03800180"));
        assertEquals(Collections.singletonList(128),
                Es10Util.extractSeqNumbers("BF2B07BF2F0480020080"));
    }

    /**
     * 空、非法或无通知数据返回空列表。
     */
    @Test
    public void testExtractSeqNumbers_HandlesEmptyAndInvalidData() {
        assertTrue(Es10Util.extractSeqNumbers(null).isEmpty());
        assertTrue(Es10Util.extractSeqNumbers("").isEmpty());
        assertTrue(Es10Util.extractSeqNumbers("XYZ").isEmpty());
        assertTrue(Es10Util.extractSeqNumbers("BF2B00").isEmpty());
    }

    // ==================== 测试辅助 ====================

    /**
     * 为指定通道号创建 Es10Util。
     *
     * @param channelNumber 通道号
     * @return Es10Util 实例
     */
    private Es10Util utilForChannel(int channelNumber) {
        Card card = mock(Card.class);
        CardChannel newChannel = mock(CardChannel.class);
        when(newChannel.getCard()).thenReturn(card);
        when(newChannel.getChannelNumber()).thenReturn(channelNumber);
        this.channel = newChannel;
        return new Es10Util(new SmartCard(false, newChannel));
    }

    /**
     * 重置模拟通道，使多段断言互不影响。
     */
    private void resetChannel() {
        Card card = mock(Card.class);
        channel = mock(CardChannel.class);
        when(channel.getCard()).thenReturn(card);
        when(channel.getChannelNumber()).thenReturn(DEFAULT_CHANNEL_NUMBER);
        es10Util = new Es10Util(new SmartCard(false, channel));
    }

    /**
     * 按帧顺序设置模拟通道响应。
     *
     * @param frames 每帧完整响应（数据 + SW）
     */
    private void respond(String... frames) throws CardException {
        ResponseAPDU[] responses = new ResponseAPDU[frames.length];
        for (int i = 0; i < frames.length; i++) {
            responses[i] = new ResponseAPDU(Hex.hexToBytes(frames[i]));
        }
        if (responses.length == 1) {
            when(channel.transmit(any(CommandAPDU.class))).thenReturn(responses[0]);
        } else {
            when(channel.transmit(any(CommandAPDU.class)))
                    .thenReturn(responses[0], Arrays.copyOfRange(responses, 1, responses.length));
        }
    }

    /**
     * 获取所有已发送命令的十六进制串。
     *
     * @return 命令列表
     */
    private List<String> captureCommands() throws CardException {
        ArgumentCaptor<CommandAPDU> captor = ArgumentCaptor.forClass(CommandAPDU.class);
        verify(channel, atLeastOnce()).transmit(captor.capture());
        List<String> commands = new ArrayList<>();
        for (CommandAPDU apdu : captor.getAllValues()) {
            commands.add(Hex.bytesToHex(apdu.getBytes()));
        }
        return commands;
    }
}
