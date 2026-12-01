package com.yishuifengxiao.common.tool.smartcard;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * SmartCard使用说明文档的示例驱动测试。
 *
 * <p>对应 {@code docs/guides/common-utils.md} 16.2 节的空命令、Result与FETCH数据迁移示例，
 * 测试数据集中定义，便于替换为真实业务命令后复用。</p>
 */
public class SmartCardExampleTest {

    /**
     * 文档示例输入：空命令数组
     */
    private static final String[] EMPTY_COMMANDS = {};

    /**
     * 文档示例输入：成功状态字SW1
     */
    private static final int SUCCESS_SW1 = 0x90;

    /**
     * 文档示例输入：成功状态字SW2
     */
    private static final int SUCCESS_SW2 = 0x00;

    /**
     * 文档示例输入：原始命令业务数据
     */
    private static final String BUSINESS_DATA = "AABB";

    /**
     * 文档示例输入：FETCH返回的D0主动式命令数据
     */
    private static final String FETCH_DATA = "D00D8103010500820281829902090A";

    /**
     * 文档示例输入：TERMINAL RESPONSE响应中的非业务数据
     */
    private static final String TERMINAL_RESPONSE_DATA = "CCDD";

    /**
     * 验证文档中的五个高级传输入口在空命令时均返回空Result。
     */
    @Test
    public void testEmptyCommandExamples() {
        SmartCard card = new SmartCard();

        SmartCard.Result current = card.transmitInCurrentChannel(EMPTY_COMMANDS);
        SmartCard.Result temporary = card.transmitInNewChannel(EMPTY_COMMANDS);
        SmartCard.Result temporaryWithIsr = card.transmitInNewChannelWithIsr(EMPTY_COMMANDS);
        SmartCard.Result eidCurrent = card.transmit81E2InCurrentChannel(EMPTY_COMMANDS);
        SmartCard.Result eidTemporary = card.transmit81E2InNewChannelWithIsr(EMPTY_COMMANDS);

        assertTrue(current.isEmpty() && temporary.isEmpty() && temporaryWithIsr.isEmpty());
        assertTrue(eidCurrent.isEmpty() && eidTemporary.isEmpty());
    }

    /**
     * 验证文档中的Result保存ApduResult并聚合成功状态示例。
     */
    @Test
    public void testResultExample() {
        SmartCard.Result batch = new SmartCard.Result();

        batch.add(new SmartCard.ApduResult().setSw1(SUCCESS_SW1).setSw2(SUCCESS_SW2));

        assertTrue(batch.isAllSuccess());
        assertFalse(batch.isAnyFailure());
    }

    /**
     * 验证文档中将D0主动式命令解析从data迁移到getFetchData的示例。
     */
    @Test
    public void testFetchDataMigrationExample() {
        SmartCard.ApduResult result = new SmartCard.ApduResult()
                .setData(BUSINESS_DATA)
                .addRecord(new SmartCard.ExecuteRecord("8010000000", BUSINESS_DATA + "910F"))
                .addRecord(new SmartCard.ExecuteRecord("801200000F", FETCH_DATA + "9000"))
                .addRecord(new SmartCard.ExecuteRecord("801400000C810301050082028281830100",
                        TERMINAL_RESPONSE_DATA + "9000"));

        assertEquals(BUSINESS_DATA, result.getData());
        assertEquals(FETCH_DATA, result.getFetchData());
    }
}
