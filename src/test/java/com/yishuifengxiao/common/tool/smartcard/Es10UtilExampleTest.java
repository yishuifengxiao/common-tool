package com.yishuifengxiao.common.tool.smartcard;

import com.yishuifengxiao.common.tool.lang.Hex;
import com.yishuifengxiao.common.tool.lang.TLV;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Es10Util 使用说明示例驱动测试。
 *
 * <p>对应 {@code docs/guides/common-utils.md} 第 16.3 节的示例，示例输入与预期输出
 * 集中定义在文件顶部常量区。拿到真实卡片数据后，只需替换顶部常量即可快速验证。</p>
 *
 * @author yishui
 * @version 1.0.0
 * @date 2026/11/29
 */
public class Es10UtilExampleTest {

    // ==================== 示例数据（集中管理） ====================

    /**
     * 选择 ISD-R 应用的 APDU（逻辑通道 1，成功状态字 9000）
     */
    private static final String SELECT_ISR_COMMAND = "01A4040010A0000005591010FFFFFFFF8900000100";

    /**
     * 选择 ISD-R 应用的模拟响应
     */
    private static final String SELECT_ISR_RESPONSE = "9000";

    /**
     * 示例 1：GetEID 的预期请求 APDU（逻辑通道 1）
     */
    private static final String EXAMPLE_1_EXPECTED_COMMAND = "81E2910006BF3E035C015A";

    /**
     * 示例 1：GetEID 的预期返回 EID
     */
    private static final String EXAMPLE_1_EXPECTED_EID = "F4904A00000000000000000000000011";

    /**
     * 示例 1：GetEID 返回节点的预期完整 TLV
     */
    private static final String EXAMPLE_1_EXPECTED_TLV = "5A10" + EXAMPLE_1_EXPECTED_EID;

    /**
     * 示例 1：模拟卡片返回的完整响应（BF3E + 5A + SW=9000）
     */
    private static final String EXAMPLE_1_CARD_RESPONSE =
            "BF3E12" + "5A10" + EXAMPLE_1_EXPECTED_EID + "9000";

    /**
     * 示例 2：RetrieveNotificationsList 的模拟响应（含 transactionId [0] 与 seqNumber=5）
     */
    private static final String EXAMPLE_2_CARD_RESPONSE =
            "BF2B0F" + "BF370C" + "A00A" + "80020A0B" + "BF2F03800105";

    /**
     * 示例 2：预期提取到的 seqNumber 列表
     */
    private static final List<Integer> EXAMPLE_2_EXPECTED_SEQ_NUMBERS = Collections.singletonList(5);

    /**
     * 示例 3：eUICCMemoryReset 的预期请求 APDU（删除 Operational Profile）
     */
    private static final String EXAMPLE_3_EXPECTED_COMMAND = "81E2910007BF640482020180";

    /**
     * 示例 3：模拟卡片返回的 resetResult=0
     */
    private static final String EXAMPLE_3_CARD_RESPONSE = "BF6403020100" + "9000";

    /**
     * 示例 3：预期 resetResult
     */
    private static final int EXAMPLE_3_EXPECTED_RESULT = 0;

    // ==================== 示例用例 ====================

    /**
     * 对应使用说明示例 1：先选择 ISD-R，再获取 EID。
     */
    @Test
    public void testExample1_GetEid() throws Exception {
        CardChannel channel = mockCardChannel();
        respond(channel, SELECT_ISR_RESPONSE, EXAMPLE_1_CARD_RESPONSE);

        SmartCard card = new SmartCard(false, channel);
        Es10Util es10Util = new Es10Util(card);

        TLV.TlvNode eidNode = es10Util.getEid();
        assertEquals(EXAMPLE_1_EXPECTED_EID, eidNode.value());
        assertEquals(EXAMPLE_1_EXPECTED_TLV, eidNode.tlvVal());
        assertEquals(Arrays.asList(SELECT_ISR_COMMAND, EXAMPLE_1_EXPECTED_COMMAND),
                captureCommands(channel));
    }

    /**
     * 对应使用说明示例 2：拉取通知列表并提取 seqNumber。
     */
    @Test
    public void testExample2_ExtractSeqNumbers() throws Exception {
        CardChannel channel = mockCardChannel();
        respond(channel, SELECT_ISR_RESPONSE, EXAMPLE_2_CARD_RESPONSE + "9000");

        SmartCard card = new SmartCard(false, channel);
        Es10Util es10Util = new Es10Util(card);

        TLV.TlvNode responseNode = es10Util.retrieveNotificationsList();
        assertEquals(EXAMPLE_2_CARD_RESPONSE, responseNode.tlvVal());
        assertEquals(EXAMPLE_2_EXPECTED_SEQ_NUMBERS,
                Es10Util.extractSeqNumbers(responseNode.value()));
    }

    /**
     * 对应使用说明示例 3：执行 eUICCMemoryReset。
     */
    @Test
    public void testExample3_EuiccMemoryReset() throws Exception {
        CardChannel channel = mockCardChannel();
        respond(channel, SELECT_ISR_RESPONSE, EXAMPLE_3_CARD_RESPONSE);

        SmartCard card = new SmartCard(false, channel);
        Es10Util es10Util = new Es10Util(card);

        assertEquals(EXAMPLE_3_EXPECTED_RESULT, es10Util.euiccMemoryReset(true, false, false));
        assertEquals(Arrays.asList(SELECT_ISR_COMMAND, EXAMPLE_3_EXPECTED_COMMAND),
                captureCommands(channel));
    }

    // ==================== 测试辅助 ====================

    /**
     * 创建可用于构造 SmartCard 的模拟通道（逻辑通道 1）。
     *
     * @return 模拟通道
     */
    private static CardChannel mockCardChannel() throws CardException {
        Card card = mock(Card.class);
        CardChannel channel = mock(CardChannel.class);
        when(channel.getCard()).thenReturn(card);
        when(channel.getChannelNumber()).thenReturn(1);
        return channel;
    }

    /**
     * 按帧顺序设置模拟通道的响应。
     *
     * @param channel 模拟通道
     * @param frames  每帧完整响应（数据 + SW）
     */
    private static void respond(CardChannel channel, String... frames) throws CardException {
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
     * @param channel 模拟通道
     * @return 命令列表
     */
    private static List<String> captureCommands(CardChannel channel) throws CardException {
        ArgumentCaptor<CommandAPDU> captor = ArgumentCaptor.forClass(CommandAPDU.class);
        verify(channel, atLeastOnce()).transmit(captor.capture());
        List<String> commands = new ArrayList<>();
        for (CommandAPDU apdu : captor.getAllValues()) {
            commands.add(Hex.bytesToHex(apdu.getBytes()));
        }
        return commands;
    }
}
