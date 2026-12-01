package com.yishuifengxiao.common.tool.smartcard;

import com.yishuifengxiao.common.tool.lang.TLV;
import lombok.extern.slf4j.Slf4j;
import org.junit.Before;
import org.junit.Ignore;
import org.junit.Test;

import java.util.List;

@Ignore
@Slf4j
public class Es10ExampleTest {
    private static volatile SmartCard smartCard;

    private static volatile Es10Helper es10Helper;

    public static synchronized SmartCard smartCard() {
        if (smartCard == null) {
            synchronized (SmartCard.class) {
                if (smartCard == null) {
                    try {
                        SmartCard newCard = new SmartCard();
                        List<String> terminalNames = newCard.getCardTerminalNames();
                        if (terminalNames == null || terminalNames.isEmpty()) {
                            log.error("No card terminal available");
                            return null;
                        }
                        newCard.connect(terminalNames.get(0));
                        smartCard = newCard;
                    } catch (Throwable e) {
                        // log.error("Failed to initialize smart card", e);
                    }
                }
            }
        }
        return smartCard;
    }

    @Before
    public void before() {
           try{
               smartCard();
               es10Helper = new Es10Helper(this.smartCard);
           } catch (Exception e) {
              log.error("Failed to initialize smart card", e);
           }

    }

    @Test
    public void test_getEid() {
        TLV.TlvNode eid = es10Helper.getEid();
        log.info("eid: {}", eid);
        assert eid.value().length() == 32;
    }

    @Test
    public void test_getEuiccChallenge() {
        TLV.TlvNode euiccChallenge = es10Helper.getEuiccChallenge();
        log.info("euiccChallenge: {}", euiccChallenge);
        assert euiccChallenge.value().length() == 32;
    }

    @Test
    public void test_getEuiccInfo1() {
        TLV.TlvNode eUICCInfo1 = es10Helper.getEuiccInfo1();
        log.info("eUICCInfo1: {}", eUICCInfo1);
        log.info("eUICCInfo1 tlv: {}", eUICCInfo1.encode());
    }

    @Test
    public void test_getEuiccInfo2() {
        TLV.TlvNode eUICCInfo2 = es10Helper.getEuiccInfo2();
        log.info("eUICCInfo2: {}", eUICCInfo2);
        log.info("eUICCInfo2 tlv: {}", eUICCInfo2.encode());
    }

    @Test
    public void getRat() {
        TLV.TlvNode rat = es10Helper.getRat();
        log.info("rat: {}", rat);
        log.info("rat tlv: {}", rat.encode());
    }

    @Test
    public void retrieveNotificationsList() {
        TLV.TlvNode retrieveNotificationsList = es10Helper.retrieveNotificationsList();
        log.info("retrieveNotificationsList: {}", retrieveNotificationsList);
        log.info("retrieveNotificationsList tlv: {}", retrieveNotificationsList.encode());
    }

    @Test
    public void getEuiccConfiguredAddresses() {
        Es10Helper.EuiccConfiguredAddresses euiccConfiguredAddresses = es10Helper.getEuiccConfiguredAddresses();
        log.info("euiccConfiguredAddresses: {}", euiccConfiguredAddresses);
        log.info("euiccConfiguredAddresses tlv: {}", euiccConfiguredAddresses.getTlvNode().encode());
    }

    @Test
    public void euiccCiPKIdListForVerification() {
        List<TLV.TlvNode> euiccCiPKIdListForVerification = es10Helper.euiccCiPKIdListForVerification();
        log.info("euiccCiPKIdListForVerification: {}", euiccCiPKIdListForVerification);
        log.info("euiccCiPKIdListForVerification tlv: {}", euiccCiPKIdListForVerification.get(0).encode());
    }

    @Test
    public void euiccCiPKIdListForSigning() {
        List<TLV.TlvNode> euiccCiPKIdListForSigning = es10Helper.euiccCiPKIdListForSigning();
        log.info("euiccCiPKIdListForSigning: {}", euiccCiPKIdListForSigning);
        log.info("euiccCiPKIdListForSigning tlv: {}", euiccCiPKIdListForSigning.get(0).encode());
    }

}
