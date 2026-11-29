package com.yishuifengxiao.common.tool.smartcard;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.yishuifengxiao.common.tool.exception.UncheckedException;
import com.yishuifengxiao.common.tool.lang.Hex;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

import javax.smartcardio.Card;
import javax.smartcardio.CardChannel;
import javax.smartcardio.CardException;
import javax.smartcardio.CommandAPDU;
import javax.smartcardio.ResponseAPDU;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * SmartCard单元测试类
 * 主要测试不依赖智能卡硬件的核心逻辑功能
 */
public class SmartCardTest {

    private SmartCard smartCard;

    /**
     * 91xx测试使用的TERMINAL PROFILE命令
     */
    private static final String TERMINAL_PROFILE = "8010000022FFFFFFFFFFFFFF1FFFFF0302FFFF9FFFEFDFFF0FFF0FFFFF0FFF03003F7FFF03FFFF20";

    /**
     * 91xx后的FETCH命令
     */
    private static final String FETCH_COMMAND = "801200000F";

    /**
     * FETCH返回的SET UP EVENT LIST主动式命令数据
     */
    private static final String FETCH_DATA = "D00D8103010500820281829902090A";

    /**
     * 根据FETCH数据构造的TERMINAL RESPONSE命令
     */
    private static final String TERMINAL_RESPONSE = "801400000C810301050082028281830100";

    @Before
    public void setUp() {
        smartCard = new SmartCard();
    }

    /**
     * 测试转换十六进制命令为CommandAPDU - 有效输入
     */
    @Test
    public void testConvertToCommandApdu_ValidHex() {
        String hexCommand = "00A4040010A0000005591010FFFFFFFF8900000100";

        CommandAPDU result = smartCard.convertToCommandApdu(hexCommand);

        assertNotNull(result);
        assertEquals(hexCommand.length() / 2, result.getBytes().length);
    }

    /**
     * 测试转换十六进制命令为CommandAPDU - 带空格
     */
    @Test
    public void testConvertToCommandApdu_WithSpaces() {
        String hexCommand = "00 A4 04 00 10 A0 00 00 05 59 10 10 FF FF FF FF 89 00 00 01 00";

        CommandAPDU result = smartCard.convertToCommandApdu(hexCommand);

        assertNotNull(result);
    }

    /**
     * 测试转换十六进制命令为CommandAPDU - 非十六进制数据
     */
    @Test(expected = UncheckedException.class)
    public void testConvertToCommandApdu_NonHex() {
        smartCard.convertToCommandApdu("GGHHIJKL");
    }

    /**
     * 测试转换十六进制命令为CommandAPDU - 奇数长度
     */
    @Test(expected = UncheckedException.class)
    public void testConvertToCommandApdu_OddLength() {
        smartCard.convertToCommandApdu("00A404001");
    }

    /**
     * 测试转换十六进制命令为CommandAPDU - null输入
     */
    @Test(expected = UncheckedException.class)
    public void testConvertToCommandApdu_NullInput() {
        smartCard.convertToCommandApdu(null);
    }

    /**
     * 测试转换十六进制命令为CommandAPDU - 空字符串
     */
    @Test(expected = UncheckedException.class)
    public void testConvertToCommandApdu_EmptyString() {
        smartCard.convertToCommandApdu("");
    }

    /**
     * 测试分割命令 - 短命令不分包
     */
    @Test
    public void testSplitCommand_ShortCommand() throws Exception {
        // 使用反射调用私有方法
        java.lang.reflect.Method method = SmartCard.class.getDeclaredMethod("splitCommand", String.class);
        method.setAccessible(true);

        String shortCommand = "00A4040010";
        @SuppressWarnings("unchecked")
        List<String> result = (List<String>) method.invoke(smartCard, shortCommand);

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals(shortCommand, result.get(0));
    }

    /**
     * 测试分割命令 - 长命令分包
     * 注意：splitCommand使用十六进制字符串长度与MAX_CHUNK_SIZE(510)比较
     * 因此超过510个十六进制字符（255字节）就会分包
     */
    @Test
    public void testSplitCommand_LongCommand() throws Exception {
        // 使用反射调用私有方法
        java.lang.reflect.Method method = SmartCard.class.getDeclaredMethod("splitCommand", String.class);
        method.setAccessible(true);

        // 构造一个超过510个十六进制字符的命令（600个十六进制字符 = 300字节）
        StringBuilder longCommand = new StringBuilder();
        for (int i = 0; i < 300; i++) {
            longCommand.append("FF");
        }

        @SuppressWarnings("unchecked")
        List<String> result = (List<String>) method.invoke(smartCard, longCommand.toString());

        assertNotNull(result);
        assertTrue(result.size() > 1);
        // 验证每个分包的长度不超过限制（510个十六进制字符）
        for (String chunk : result) {
            assertTrue("分包长度不应超过510个十六进制字符", 
                    chunk.length() <= 510);
        }
    }

    /**
     * 测试分割命令 - 空命令
     */
    @Test
    public void testSplitCommand_EmptyCommand() throws Exception {
        // 使用反射调用私有方法
        java.lang.reflect.Method method = SmartCard.class.getDeclaredMethod("splitCommand", String.class);
        method.setAccessible(true);

        @SuppressWarnings("unchecked")
        List<String> result = (List<String>) method.invoke(smartCard, "");

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("", result.get(0));
    }

    /**
     * 测试分割命令 - null命令
     */
    @Test
    public void testSplitCommand_NullCommand() throws Exception {
        // 使用反射调用私有方法
        java.lang.reflect.Method method = SmartCard.class.getDeclaredMethod("splitCommand", String.class);
        method.setAccessible(true);

        @SuppressWarnings("unchecked")
        List<String> result = (List<String>) method.invoke(smartCard, (String) null);

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("", result.get(0));
    }

    /**
     * 测试分割命令 - 正好等于最大长度的命令
     * 注意：MAX_CHUNK_SIZE=510是字节数，对应1020个十六进制字符
     * splitCommand方法中使用的是十六进制字符串长度与MAX_CHUNK_SIZE比较
     * 因此这里应该构造长度为510的十六进制字符串（255字节）
     */
    @Test
    public void testSplitCommand_ExactlyMaxSize() throws Exception {
        // 使用反射调用私有方法
        java.lang.reflect.Method method = SmartCard.class.getDeclaredMethod("splitCommand", String.class);
        method.setAccessible(true);

        // 构造正好510个十六进制字符的命令（255字节）
        StringBuilder command = new StringBuilder();
        for (int i = 0; i < 255; i++) {
            command.append("FF");
        }

        @SuppressWarnings("unchecked")
        List<String> result = (List<String>) method.invoke(smartCard, command.toString());

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals(command.toString(), result.get(0));
    }

    /**
     * 测试分割命令 - 超过最大长度一个字符的命令
     * 注意：splitCommand使用十六进制字符串长度与MAX_CHUNK_SIZE(510)比较
     */
    @Test
    public void testSplitCommand_OneByteOverMaxSize() throws Exception {
        // 使用反射调用私有方法
        java.lang.reflect.Method method = SmartCard.class.getDeclaredMethod("splitCommand", String.class);
        method.setAccessible(true);

        // 构造511个十六进制字符的命令（255.5字节，实际会按字符串处理）
        StringBuilder command = new StringBuilder();
        for (int i = 0; i < 255; i++) {
            command.append("FF");
        }
        command.append("0"); // 再加一个字符，总共511个十六进制字符

        @SuppressWarnings("unchecked")
        List<String> result = (List<String>) method.invoke(smartCard, command.toString());

        assertNotNull(result);
        assertEquals(2, result.size());
        assertEquals(510, result.get(0).length()); // 第一个分包应该是510个十六进制字符
        assertEquals(1, result.get(1).length()); // 第二个分包应该是1个十六进制字符
    }

    /**
     * 测试ApduResult的isSuccess方法 - SW1=0x90成功
     */
    @Test
    public void testApduResult_IsSuccess_SW1_90() {
        SmartCard.ApduResult result = new SmartCard.ApduResult();
        result.setSw1(0x90);
        result.setSw2(0x00);
        assertTrue("SW1=0x90应该被认为是成功的", result.isSuccess());
    }

    /**
     * 测试ApduResult的isSuccess方法 - SW1=0x61需要更多数据
     */
    @Test
    public void testApduResult_IsSuccess_SW1_61() {
        SmartCard.ApduResult result = new SmartCard.ApduResult();
        result.setSw1(0x61);
        result.setSw2(0x05);
        assertTrue("SW1=0x61应该被认为是成功的（需要继续拉取）", result.isSuccess());
    }

    /**
     * 测试ApduResult的isSuccess方法 - SW1=0x6A失败
     */
    @Test
    public void testApduResult_IsSuccess_SW1_6A() {
        SmartCard.ApduResult result = new SmartCard.ApduResult();
        result.setSw1(0x6A);
        result.setSw2(0x82);
        assertFalse("SW1=0x6A不应该被认为是成功的", result.isSuccess());
    }

    /**
     * 测试ApduResult的isSuccess方法 - SW1=0x6F失败
     */
    @Test
    public void testApduResult_IsSuccess_SW1_6F() {
        SmartCard.ApduResult result = new SmartCard.ApduResult();
        result.setSw1(0x6F);
        result.setSw2(0x00);
        assertFalse("SW1=0x6F不应该被认为是成功的", result.isSuccess());
    }

    /**
     * 测试ApduResult的链式调用
     */
    @Test
    public void testApduResult_ChainCall() {
        SmartCard.ExecuteRecord record = new SmartCard.ExecuteRecord("00A4040010", "9000");

        SmartCard.ApduResult result = new SmartCard.ApduResult()
                .setData("ABCD")
                .setSw1(0x90)
                .setSw2(0x00)
                .addRecord(record);

        assertEquals("ABCD", result.getData());
        assertEquals(0x90, result.getSw1());
        assertEquals(0x00, result.getSw2());
        assertEquals(1, result.getRecords().size());
    }

    /**
     * 测试ApduResult批量添加记录
     */
    @Test
    public void testApduResult_AddRecords() {
        SmartCard.ExecuteRecord record1 = new SmartCard.ExecuteRecord("00A4040010", "9000");
        SmartCard.ExecuteRecord record2 = new SmartCard.ExecuteRecord("00B0000010", "6A82");

        SmartCard.ApduResult result = new SmartCard.ApduResult()
                .addRecords(java.util.Arrays.asList(record1, record2));

        assertEquals(2, result.getRecords().size());
    }

    /**
     * 测试ExecuteRecord的构造函数和getter/setter
     */
    @Test
    public void testExecuteRecord() {
        SmartCard.ExecuteRecord record = new SmartCard.ExecuteRecord("00A4040010", "9000");

        assertEquals("00A4040010", record.getRequest());
        assertEquals("9000", record.getResponse());

        // 测试setter
        record.setRequest("00B0000010");
        record.setResponse("6A82");
        assertEquals("00B0000010", record.getRequest());
        assertEquals("6A82", record.getResponse());
    }

    /**
     * 测试ExecuteRecord的链式调用
     */
    @Test
    public void testExecuteRecord_ChainCall() {
        SmartCard.ExecuteRecord record = new SmartCard.ExecuteRecord()
                .setRequest("00A4040010")
                .setResponse("9000");

        assertEquals("00A4040010", record.getRequest());
        assertEquals("9000", record.getResponse());
    }

    /**
     * 测试ApduResult默认初始化records列表
     */
    @Test
    public void testApduResult_DefaultRecords() {
        SmartCard.ApduResult result = new SmartCard.ApduResult();

        assertNotNull(result.getRecords());
        assertTrue(result.getRecords().isEmpty());
    }

    /**
     * 测试getFetchData的空记录、多周期及非法记录边界
     */
    @Test
    public void testApduResult_GetFetchDataBoundaries() {
        assertEquals("", new SmartCard.ApduResult().getFetchData());
        assertEquals("", new SmartCard.ApduResult(null, null, 0x90, 0x00).getFetchData());

        SmartCard.ApduResult result = new SmartCard.ApduResult().addRecords(Arrays.asList(
                new SmartCard.ExecuteRecord(TERMINAL_PROFILE, "910F"),
                new SmartCard.ExecuteRecord(FETCH_COMMAND, "D001AA9000"),
                new SmartCard.ExecuteRecord(TERMINAL_RESPONSE, "9000"),
                new SmartCard.ExecuteRecord(TERMINAL_PROFILE, "910F"),
                new SmartCard.ExecuteRecord(FETCH_COMMAND, "D001BB9000"),
                new SmartCard.ExecuteRecord(TERMINAL_RESPONSE, "9000"),
                null,
                new SmartCard.ExecuteRecord("INVALID", FETCH_DATA + "9000")));

        assertEquals("D001AAD001BB", result.getFetchData());
    }

    /**
     * 测试未连接时获取读卡器名称返回空列表
     */
    @Test
    public void testGetCardTerminalNames_NoConnection() {
        // 在没有真实读卡器的环境中，应该返回空列表而不是抛出异常
        java.util.List<String> names = smartCard.getCardTerminalNames();

        assertNotNull(names);
        assertTrue(names.isEmpty());
    }

    /**
     * 测试未连接时根据状态过滤获取读卡器返回空列表
     */
    @Test
    public void testGetCardTerminals_NoConnection() {
        // 在没有真实读卡器的环境中，应该返回空列表
        java.util.List<String> names = smartCard.getCardTerminals(
                javax.smartcardio.CardTerminals.State.CARD_INSERTION);

        assertNotNull(names);
        assertTrue(names.isEmpty());
    }

    /**
     * 测试未连接时尝试断开连接不会抛出异常
     */
    @Test
    public void testDisconnect_NotConnected() {
        SmartCard result = smartCard.disconnect();

        assertNotNull(result);
        assertSame(smartCard, result);
    }

    /**
     * 测试尝试连接不存在的终端抛出异常
     */
    @Test(expected = UncheckedException.class)
    public void testConnect_TerminalNotFound() {
        // 在没有真实读卡器的环境中，尝试连接不存在的终端会抛出异常
        smartCard.connect("NonExistentReader");
    }



    /**
     * 测试未连接时在新逻辑通道上执行命令抛出异常
     */
    @Test(expected = UncheckedException.class)
    public void testTransmitWithNewLogicalChannel_NotConnected() {
        smartCard.transmitInNewChannel("00A4040010");
    }

    /**
     * 测试91xx依次触发8012 FETCH和8014 TERMINAL RESPONSE
     */
    @Test
    public void testTransmitInCurrentChannel_91FetchThenTerminalResponse() throws Exception {
        CardChannel channel = mockChannel();
        when(channel.transmit(any(CommandAPDU.class))).thenReturn(
                response("910F"), response(FETCH_DATA + "9000"), response("9000"));
        SmartCard card = new SmartCard(true, channel);

        SmartCard.ApduResult result = card.transmitInCurrentChannel(TERMINAL_PROFILE).first();

        ArgumentCaptor<CommandAPDU> captor = ArgumentCaptor.forClass(CommandAPDU.class);
        verify(channel, times(3)).transmit(captor.capture());
        assertArrayEquals(Hex.hexToBytes(TERMINAL_PROFILE), captor.getAllValues().get(0).getBytes());
        assertArrayEquals(Hex.hexToBytes(FETCH_COMMAND), captor.getAllValues().get(1).getBytes());
        assertArrayEquals(Hex.hexToBytes(TERMINAL_RESPONSE), captor.getAllValues().get(2).getBytes());
        assertTrue(result.getData().isEmpty());
        assertEquals(FETCH_DATA, result.getFetchData());
        assertEquals(3, result.getRecords().size());
        assertTrue(result.isSuccess());
    }

    /**
     * 测试FETCH数据经61xx分片时，使用FETCH和GET RESPONSE的完整数据构造8014
     */
    @Test
    public void testTransmitInCurrentChannel_91FetchWith61Continuation() throws Exception {
        CardChannel channel = mockChannel();
        when(channel.transmit(any(CommandAPDU.class))).thenReturn(
                response("910F"),
                response("D00D810301610A"),
                response("0500820281829902090A9000"),
                response("9000"));
        SmartCard card = new SmartCard(true, channel);

        SmartCard.ApduResult result = card.transmitInCurrentChannel(TERMINAL_PROFILE).first();

        ArgumentCaptor<CommandAPDU> captor = ArgumentCaptor.forClass(CommandAPDU.class);
        verify(channel, times(4)).transmit(captor.capture());
        assertArrayEquals(Hex.hexToBytes(TERMINAL_PROFILE), captor.getAllValues().get(0).getBytes());
        assertArrayEquals(Hex.hexToBytes(FETCH_COMMAND), captor.getAllValues().get(1).getBytes());
        assertArrayEquals(Hex.hexToBytes("00C000000A"), captor.getAllValues().get(2).getBytes());
        assertArrayEquals(Hex.hexToBytes(TERMINAL_RESPONSE), captor.getAllValues().get(3).getBytes());
        assertTrue(result.getData().isEmpty());
        assertEquals(FETCH_DATA, result.getFetchData());
        assertEquals(4, result.getRecords().size());
        assertTrue(result.isSuccess());
    }

    /**
     * 测试data只保留原始命令业务数据，FETCH通过getFetchData获取，原始报文仍可从records追溯
     */
    @Test
    public void testTransmitInCurrentChannel_91DataContainsOnlyOriginalBusinessData() throws Exception {
        CardChannel channel = mockChannel();
        when(channel.transmit(any(CommandAPDU.class))).thenReturn(
                response("AABB910F"), response(FETCH_DATA + "9000"), response("CCDD9000"));
        SmartCard card = new SmartCard(true, channel);

        SmartCard.ApduResult result = card.transmitInCurrentChannel(TERMINAL_PROFILE).first();

        assertEquals("AABB", result.getData());
        assertEquals(FETCH_DATA, result.getFetchData());
        assertEquals(FETCH_DATA + "9000", result.getRecords().get(1).getResponse());
        assertEquals("CCDD9000", result.getRecords().get(2).getResponse());
        verify(channel, times(3)).transmit(any(CommandAPDU.class));
        assertTrue(result.isSuccess());
    }

    /**
     * 测试81E2协议保持原有91xx连续FETCH行为，不错误追加8014
     */
    @Test
    public void testTransmit81E2InChannel_91DoesNotSendTerminalResponse() throws Exception {
        CardChannel channel = mockChannel();
        when(channel.transmit(any(CommandAPDU.class))).thenReturn(
                response("9102"), response("BF3E015A9000"));
        SmartCard card = new SmartCard(true, channel);

        SmartCard.ApduResult result = card.transmit81E2InChannel(channel, "0102");

        ArgumentCaptor<CommandAPDU> captor = ArgumentCaptor.forClass(CommandAPDU.class);
        verify(channel, times(2)).transmit(captor.capture());
        assertArrayEquals(Hex.hexToBytes("81E29100020102"), captor.getAllValues().get(0).getBytes());
        assertArrayEquals(Hex.hexToBytes("8012000002"), captor.getAllValues().get(1).getBytes());
        assertEquals("BF3E015A", result.getData());
        assertEquals("", result.getFetchData());
        assertTrue(result.isSuccess());
    }

    /**
     * 测试多分包 81E2 构造：中间包与最后一包都不追加 Le，与 COMMAND_EID 的 case 3 形态一致。
     */
    @Test
    public void testTransmit81E2InChannel_MultiChunkHasNoLe() throws Exception {
        CardChannel channel = mockChannel();
        when(channel.transmit(any(CommandAPDU.class))).thenReturn(response("9000"), response("9000"));
        SmartCard card = new SmartCard(true, channel);
        String payload = "AB".repeat(256);

        card.transmit81E2InChannel(channel, payload);

        ArgumentCaptor<CommandAPDU> captor = ArgumentCaptor.forClass(CommandAPDU.class);
        verify(channel, times(2)).transmit(captor.capture());
        assertEquals("81E21100FF" + "AB".repeat(255),
                Hex.bytesToHex(captor.getAllValues().get(0).getBytes()));
        assertEquals("81E2910101AB",
                Hex.bytesToHex(captor.getAllValues().get(1).getBytes()));
    }

    /**
     * 测试 ES10 STORE DATA（INS=E2）返回 91xx 且 FETCH 为完整 D0 时，仍构造 8014，
     * 且 D0 数据不写入业务 data。
     */
    @Test
    public void testTransmitInCurrentChannel_Es10StoreData91SendsTerminalResponse() throws Exception {
        String storeData = "81E2910003BF2200";
        CardChannel channel = mockChannel();
        when(channel.transmit(any(CommandAPDU.class))).thenReturn(
                response("BF2203800101" + "9110"),
                response(FETCH_DATA + "9000"),
                response("9000"));
        SmartCard card = new SmartCard(true, channel);

        SmartCard.ApduResult result = card.transmitInCurrentChannel(storeData).first();

        ArgumentCaptor<CommandAPDU> captor = ArgumentCaptor.forClass(CommandAPDU.class);
        verify(channel, times(3)).transmit(captor.capture());
        assertArrayEquals(Hex.hexToBytes(storeData), captor.getAllValues().get(0).getBytes());
        assertArrayEquals(Hex.hexToBytes("8012000010"), captor.getAllValues().get(1).getBytes());
        assertArrayEquals(Hex.hexToBytes(TERMINAL_RESPONSE), captor.getAllValues().get(2).getBytes());
        assertEquals("BF2203800101", result.getData());
        assertEquals(FETCH_DATA, result.getFetchData());
        assertTrue(result.isSuccess());
    }

    /**
     * 测试 ES10 的 case-3 命令收到 6Cxx 时不会把最后一个数据字节当作 Le 覆盖。
     */
    @Test
    public void testTransmitInCurrentChannel_Es10WrongLeCase3DoesNotOverwriteData() throws Exception {
        String storeData = "81E2910003BF2200";
        CardChannel channel = mockChannel();
        when(channel.transmit(any(CommandAPDU.class))).thenReturn(response("6C10"));
        SmartCard card = new SmartCard(true, channel);

        SmartCard.ApduResult result = card.transmitInCurrentChannel(storeData).first();

        assertFalse(result.isSuccess());
        assertEquals("6C10", result.swHex());
        ArgumentCaptor<CommandAPDU> captor = ArgumentCaptor.forClass(CommandAPDU.class);
        verify(channel, times(1)).transmit(captor.capture());
        assertArrayEquals(Hex.hexToBytes(storeData), captor.getAllValues().get(0).getBytes());
    }

    /**
     * 测试短格式 case-4 命令收到 6Cxx 时按 SW2 修正最后一个字节的 Le。
     */
    @Test
    public void testTransmitInChannelWithoutAutoPull_WrongLeCase4ReplacesLe() throws Exception {
        String command = "80CA000004AABBCCDD00";
        CardChannel channel = mockChannel();
        when(channel.transmit(any(CommandAPDU.class))).thenReturn(response("6C08"), response("9000"));
        SmartCard card = new SmartCard(false, channel);

        SmartCard.ApduResult result = card.transmitInChannelWithoutAutoPull(channel, command);

        assertEquals("9000", result.swHex());
        ArgumentCaptor<CommandAPDU> captor = ArgumentCaptor.forClass(CommandAPDU.class);
        verify(channel, times(2)).transmit(captor.capture());
        assertArrayEquals(Hex.hexToBytes("80CA000004AABBCCDD08"),
                captor.getAllValues().get(1).getBytes());
    }

    /**
     * 测试传输抛 CardException 时复位连接状态，使后续可触发自动重连。
     */
    @Test
    public void testTransmitInCurrentChannel_CardExceptionResetsConnectionState() throws Exception {
        CardChannel channel = mockChannel();
        when(channel.transmit(any(CommandAPDU.class))).thenThrow(new CardException("reader removed"));
        SmartCard card = new SmartCard(true, channel);
        assertTrue(card.isConnected());

        try {
            card.transmitInCurrentChannel(TERMINAL_PROFILE);
            fail("CardException 应抛出 UncheckedException");
        } catch (UncheckedException e) {
            assertTrue(e.getMessage().contains("传输失败"));
        }
        assertFalse(card.isConnected());
    }

    /**
     * 测试 resetIsrSelection 复位标记后，下一次选择会重新发送 SELECT。
     */
    @Test
    public void testResetIsrSelection_ForcesReselect() throws Exception {
        CardChannel channel = mockChannel();
        when(channel.transmit(any(CommandAPDU.class))).thenReturn(response("9000"));
        SmartCard card = new SmartCard(false, channel);

        card.selectIsr();
        card.selectIsr();
        verify(channel, times(1)).transmit(any(CommandAPDU.class));

        card.resetIsrSelection();
        card.selectIsr();
        verify(channel, times(2)).transmit(any(CommandAPDU.class));
    }

    /**
     * 测试61xx只执行GET RESPONSE，不发送8014，且整个响应链持有通道锁
     */
    @Test
    public void testTransmitInCurrentChannel_61GetResponseWithChannelLock() throws Exception {
        CardChannel channel = mockChannel();
        List<ResponseAPDU> responses = Arrays.asList(response("6102"), response("ABCD9000"));
        List<Boolean> lockStates = new ArrayList<>();
        when(channel.transmit(any(CommandAPDU.class))).thenAnswer(invocation -> {
            lockStates.add(Thread.holdsLock(channel));
            return responses.get(lockStates.size() - 1);
        });
        SmartCard card = new SmartCard(true, channel);

        SmartCard.ApduResult result = card.transmitInCurrentChannel("00A4040000").first();

        ArgumentCaptor<CommandAPDU> captor = ArgumentCaptor.forClass(CommandAPDU.class);
        verify(channel, times(2)).transmit(captor.capture());
        assertArrayEquals(Hex.hexToBytes("00A4040000"), captor.getAllValues().get(0).getBytes());
        assertArrayEquals(Hex.hexToBytes("00C0000002"), captor.getAllValues().get(1).getBytes());
        assertEquals(Arrays.asList(true, true), lockStates);
        assertEquals("ABCD", result.getData());
        assertEquals("", result.getFetchData());
        assertTrue(result.isSuccess());
    }

    /**
     * 测试FETCH数据缺少必要TLV标签时拒绝发送伪造的8014
     */
    @Test
    public void testTransmitInCurrentChannel_InvalidFetchData() throws Exception {
        CardChannel channel = mockChannel();
        when(channel.transmit(any(CommandAPDU.class))).thenReturn(
                response("910F"), response("D0038101009000"));
        SmartCard card = new SmartCard(true, channel);

        try {
            card.transmitInCurrentChannel(TERMINAL_PROFILE);
            fail("非法FETCH数据应抛出异常");
        } catch (UncheckedException e) {
            assertTrue(e.getMessage().contains("8014 TERMINAL RESPONSE"));
        }

        verify(channel, times(2)).transmit(any(CommandAPDU.class));
    }

    /**
     * 测试FETCH返回失败状态时保留原失败结果且不发送8014
     */
    @Test
    public void testTransmitInCurrentChannel_FetchFailureReturnsFailure() throws Exception {
        CardChannel channel = mockChannel();
        when(channel.transmit(any(CommandAPDU.class))).thenReturn(response("9102"), response("6A88"));
        SmartCard card = new SmartCard(true, channel);

        SmartCard.ApduResult result = card.transmitInCurrentChannel(TERMINAL_PROFILE).first();

        assertFalse(result.isSuccess());
        assertEquals("6A88", result.swHex());
        verify(channel, times(2)).transmit(any(CommandAPDU.class));
    }

    /**
     * 测试FETCH返回6Cxx时保留失败状态、不发送8014，并避免污染业务data
     */
    @Test
    public void testTransmitInCurrentChannel_FetchWrongLeReturnsFailure() throws Exception {
        CardChannel channel = mockChannel();
        when(channel.transmit(any(CommandAPDU.class))).thenReturn(response("910F"), response("6C0F"));
        SmartCard card = new SmartCard(true, channel);
        Logger logger = (Logger) LoggerFactory.getLogger(SmartCard.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        SmartCard.ApduResult result;
        try {
            result = card.transmitInCurrentChannel(TERMINAL_PROFILE).first();
        } finally {
            logger.detachAppender(logs);
            logs.stop();
        }

        assertFalse(result.isSuccess());
        assertEquals("6C0F", result.swHex());
        assertTrue(result.getData().isEmpty());
        assertTrue(logs.list.stream().anyMatch(event -> event.getLevel() == Level.ERROR
                && event.getFormattedMessage().contains("未能回复 TERMINAL RESPONSE")));
        verify(channel, times(2)).transmit(any(CommandAPDU.class));
    }

    /**
     * 测试FETCH分片尚未完成又收到91xx时记录WARN，并仅使用新一轮完整FETCH数据组包
     */
    @Test
    public void testTransmitInCurrentChannel_Repeated91DiscardsPartialFetchWithWarning() throws Exception {
        CardChannel channel = mockChannel();
        when(channel.transmit(any(CommandAPDU.class))).thenReturn(
                response("910F"),
                response("D00D810301610A"),
                response("910F"),
                response(FETCH_DATA + "9000"),
                response("9000"));
        SmartCard card = new SmartCard(true, channel);
        Logger logger = (Logger) LoggerFactory.getLogger(SmartCard.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        SmartCard.ApduResult result;
        try {
            result = card.transmitInCurrentChannel(TERMINAL_PROFILE).first();
        } finally {
            logger.detachAppender(logs);
            logs.stop();
        }

        assertTrue(result.isSuccess());
        assertTrue(result.getData().isEmpty());
        assertEquals(FETCH_DATA, result.getFetchData());
        assertEquals(5, result.getRecords().size());
        assertTrue(logs.list.stream().anyMatch(event -> event.getLevel() == Level.WARN
                && event.getFormattedMessage().contains("丢弃已累积的 5 字节数据")));
        verify(channel, times(5)).transmit(any(CommandAPDU.class));
    }

    /**
     * 测试两个SmartCard实例共用通道时，其他命令不能穿插91xx自动处理链
     */
    @Test
    public void testTransmitInCurrentChannel_91ChainPreventsInterleaving() throws Exception {
        CardChannel channel = mockChannel();
        List<String> requests = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch fetchEntered = new CountDownLatch(1);
        CountDownLatch allowFetch = new CountDownLatch(1);
        when(channel.transmit(any(CommandAPDU.class))).thenAnswer(invocation -> {
            CommandAPDU command = invocation.getArgument(0);
            String request = Hex.bytesToHex(command.getBytes());
            requests.add(request);
            if (TERMINAL_PROFILE.equals(request)) {
                return response("910F");
            }
            if (FETCH_COMMAND.equals(request)) {
                fetchEntered.countDown();
                if (!allowFetch.await(5, TimeUnit.SECONDS)) {
                    throw new TimeoutException("等待FETCH放行超时");
                }
                return response(FETCH_DATA + "9000");
            }
            return response("9000");
        });
        SmartCard autoPullCard = new SmartCard(true, channel);
        SmartCard otherCard = new SmartCard(false, channel);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<?> autoPullFuture;
        Future<?> otherFuture = null;
        try {
            autoPullFuture = executor.submit(() -> autoPullCard.transmitInCurrentChannel(TERMINAL_PROFILE));
            assertTrue("未进入FETCH", fetchEntered.await(5, TimeUnit.SECONDS));
            CountDownLatch otherStarted = new CountDownLatch(1);
            otherFuture = executor.submit(() -> {
                otherStarted.countDown();
                return otherCard.transmitInCurrentChannel("00A4040000");
            });
            assertTrue(otherStarted.await(5, TimeUnit.SECONDS));
            try {
                otherFuture.get(200, TimeUnit.MILLISECONDS);
                fail("其他命令在91xx处理链完成前穿插执行");
            } catch (TimeoutException expected) {
                // 预期：其他命令必须等待通道锁
            }
            allowFetch.countDown();
            autoPullFuture.get(5, TimeUnit.SECONDS);
            otherFuture.get(5, TimeUnit.SECONDS);
        } finally {
            allowFetch.countDown();
            executor.shutdownNow();
        }

        assertEquals(Arrays.asList(TERMINAL_PROFILE, FETCH_COMMAND, TERMINAL_RESPONSE, "00A4040000"), requests);
    }

    /**
     * 测试各传输入口在空命令时返回空Result，且不要求已连接
     */
    @Test
    public void testTransmitMethods_EmptyCommands() {
        List<SmartCard.Result> results = java.util.Arrays.asList(
                smartCard.transmitInCurrentChannel((String[]) null),
                smartCard.transmitInCurrentChannel(java.util.Collections.emptyList()),
                smartCard.transmitInNewChannel((String[]) null),
                smartCard.transmitInNewChannel(java.util.Collections.emptyList()),
                smartCard.transmitInNewChannelWithIsr((String[]) null),
                smartCard.transmitInNewChannelWithIsr(java.util.Collections.emptyList()),
                smartCard.transmit81E2InCurrentChannel((String[]) null),
                smartCard.transmit81E2InCurrentChannel(java.util.Collections.emptyList()),
                smartCard.transmit81E2InNewChannelWithIsr((String[]) null),
                smartCard.transmit81E2InNewChannelWithIsr(java.util.Collections.emptyList()));

        assertEquals(10, results.size());
        for (SmartCard.Result result : results) {
            assertNotNull(result);
            assertTrue(result.isEmpty());
            assertNull(result.first());
            assertNull(result.last());
            assertTrue(result.isAllSuccess());
            assertFalse(result.isAnyFailure());
        }
    }

    /**
     * 测试Result汇总成功和失败的单条APDU结果
     */
    @Test
    public void testResult_MixedResults() {
        SmartCard.ApduResult success = new SmartCard.ApduResult().setSw1(0x90).setSw2(0x00);
        SmartCard.ApduResult failure = new SmartCard.ApduResult().setSw1(0x6A).setSw2(0x82);
        SmartCard.Result results = new SmartCard.Result();

        results.add(success);
        results.add(failure);

        assertEquals(2, results.size());
        assertSame(success, results.first());
        assertSame(failure, results.last());
        assertFalse(results.isAllSuccess());
        assertTrue(results.isAnyFailure());
    }

    /**
     * 测试未连接时在当前绑定通道上执行命令抛出异常
     */
    @Test(expected = UncheckedException.class)
    public void testTransmitInCurrentChannel_NotConnected() {
        smartCard.transmitInCurrentChannel("00A4040010");
    }

    /**
     * 测试转换十六进制命令为CommandAPDU - 小写十六进制
     */
    @Test
    public void testConvertToCommandApdu_LowercaseHex() {
        String hexCommand = "00a4040010a0000005591010ffffffff8900000100";

        CommandAPDU result = smartCard.convertToCommandApdu(hexCommand);

        assertNotNull(result);
    }

    /**
     * 测试转换十六进制命令为CommandAPDU - 混合大小写
     */
    @Test
    public void testConvertToCommandApdu_MixedCaseHex() {
        String hexCommand = "00A4040010a0000005591010fFfFfFfF8900000100";

        CommandAPDU result = smartCard.convertToCommandApdu(hexCommand);

        assertNotNull(result);
    }

    /**
     * 测试分割命令 - 非常长的命令（多个分包）
     * 注意：splitCommand使用十六进制字符串长度与MAX_CHUNK_SIZE(510)比较
     */
    @Test
    public void testSplitCommand_VeryLongCommand() throws Exception {
        // 使用反射调用私有方法
        java.lang.reflect.Method method = SmartCard.class.getDeclaredMethod("splitCommand", String.class);
        method.setAccessible(true);

        // 构造2000个十六进制字符的命令（1000字节）
        StringBuilder longCommand = new StringBuilder();
        for (int i = 0; i < 1000; i++) {
            longCommand.append("FF");
        }

        @SuppressWarnings("unchecked")
        List<String> result = (List<String>) method.invoke(smartCard, longCommand.toString());

        assertNotNull(result);
        assertTrue("应该分成多个分包", result.size() > 3);
        
        // 验证所有分包拼接后等于原命令
        StringBuilder reconstructed = new StringBuilder();
        for (String chunk : result) {
            reconstructed.append(chunk);
        }
        assertEquals(longCommand.toString(), reconstructed.toString());
    }

    /**
     * 测试ApduResult的swHex方法（通过反射）
     */
    @Test
    public void testApduResult_SwHex() throws Exception {
        SmartCard.ApduResult result = new SmartCard.ApduResult();
        result.setSw1(0x90);
        result.setSw2(0x00);

        // 使用反射调用私有方法
        java.lang.reflect.Method method = SmartCard.ApduResult.class.getDeclaredMethod("swHex");
        method.setAccessible(true);
        String swHex = (String) method.invoke(result);

        assertEquals("9000", swHex);
    }

    /**
     * 测试ApduResult的swHex方法 - 不同状态字
     */
    @Test
    public void testApduResult_SwHex_DifferentStatus() throws Exception {
        SmartCard.ApduResult result = new SmartCard.ApduResult();
        result.setSw1(0x6A);
        result.setSw2(0x82);

        // 使用反射调用私有方法
        java.lang.reflect.Method method = SmartCard.ApduResult.class.getDeclaredMethod("swHex");
        method.setAccessible(true);
        String swHex = (String) method.invoke(result);

        assertEquals("6A82", swHex);
    }

    /**
     * 测试分割命令边界情况 - 长度为1的命令
     */
    @Test
    public void testSplitCommand_SingleByte() throws Exception {
        // 使用反射调用私有方法
        java.lang.reflect.Method method = SmartCard.class.getDeclaredMethod("splitCommand", String.class);
        method.setAccessible(true);

        String command = "FF"; // 1字节
        @SuppressWarnings("unchecked")
        List<String> result = (List<String>) method.invoke(smartCard, command);

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("FF", result.get(0));
    }

    /**
     * 测试分割命令边界情况 - 长度为2的命令
     */
    @Test
    public void testSplitCommand_TwoBytes() throws Exception {
        // 使用反射调用私有方法
        java.lang.reflect.Method method = SmartCard.class.getDeclaredMethod("splitCommand", String.class);
        method.setAccessible(true);

        String command = "FFFF"; // 2字节
        @SuppressWarnings("unchecked")
        List<String> result = (List<String>) method.invoke(smartCard, command);

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("FFFF", result.get(0));
    }

    /**
     * 测试ApduResult序列化兼容性
     */
    @Test
    public void testApduResult_Serializable() {
        SmartCard.ApduResult result = new SmartCard.ApduResult();
        result.setData("ABCD");
        result.setSw1(0x90);
        result.setSw2(0x00);

        // 验证可以实现Serializable接口
        assertTrue(result instanceof java.io.Serializable);
    }

    /**
     * 测试ExecuteRecord序列化兼容性
     */
    @Test
    public void testExecuteRecord_Serializable() {
        SmartCard.ExecuteRecord record = new SmartCard.ExecuteRecord("00A4040010", "9000");

        // 验证可以实现Serializable接口
        assertTrue(record instanceof java.io.Serializable);
    }

    /**
     * selectIsr 对同一通道只发送一次 SELECT；通道失效重开后在新通道上重新选择一次。
     */
    @Test
    public void testSelectIsr_OncePerChannelAndReselectAfterReopen() throws Exception {
        Card card = mock(Card.class);
        CardChannel first = mock(CardChannel.class);
        when(first.getCard()).thenReturn(card);
        when(first.getChannelNumber()).thenReturn(0);
        when(first.transmit(any(CommandAPDU.class))).thenReturn(response("9000"));
        CardChannel second = mock(CardChannel.class);
        when(second.getCard()).thenReturn(card);
        when(second.getChannelNumber()).thenReturn(1);
        when(second.transmit(any(CommandAPDU.class))).thenReturn(response("9000"));
        when(card.openLogicalChannel()).thenReturn(second);

        SmartCard sc = new SmartCard(false, first);
        sc.selectIsr();
        sc.selectIsr();
        verify(first, times(1)).transmit(any(CommandAPDU.class));

        // 模拟绑定通道失效：cardChannel() 会释放旧通道并重新打开
        when(first.getChannelNumber()).thenThrow(new IllegalStateException("closed"));
        sc.selectIsr();
        sc.selectIsr();
        verify(second, times(1)).transmit(any(CommandAPDU.class));
    }

    /**
     * 创建可用于构造SmartCard的模拟通道。
     *
     * @return 模拟通道，默认通道号为0
     */
    private static CardChannel mockChannel() {
        CardChannel channel = mock(CardChannel.class);
        Card card = mock(Card.class);
        when(channel.getCard()).thenReturn(card);
        when(channel.getChannelNumber()).thenReturn(0);
        return channel;
    }

    /**
     * 根据完整响应十六进制串创建ResponseAPDU。
     *
     * @param hexResponse 响应数据与状态字
     * @return 响应对象
     */
    private static ResponseAPDU response(String hexResponse) {
        return new ResponseAPDU(Hex.hexToBytes(hexResponse));
    }
}
