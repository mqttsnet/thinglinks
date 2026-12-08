package com.mqttsnet.thinglinks.video.gb28181.cmd;

import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipCommandEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.session.SipDialogRegistry;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.sip.Dialog;
import javax.sip.SipFactory;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BYE 的发送路径。
 *
 * <p>JAIN-SIP 开启了 AutomaticDialogSupport：dialog 存在时自建 ClientTransaction 发
 * 会话内请求会被栈拒绝，BYE 发不出去，设备就一直推流而平台已经回收了端口。
 */
@ExtendWith(MockitoExtension.class)
class PlayCommanderByeDialogTest {

    private static final String CALL_ID = "call-id-1@10.0.0.1";

    @Test
    void byeGoesThroughTheInviteDialogWhenItIsStillHeld() throws Exception {
        SipMessageBuilder sipMessageBuilder = mock(SipMessageBuilder.class);
        SIPSender sipSender = mock(SIPSender.class);
        SipDialogRegistry registry = mock(SipDialogRegistry.class);
        Dialog dialog = mock(Dialog.class);
        Request byeFromDialog = mock(Request.class);
        when(byeFromDialog.getHeader(CSeqHeader.NAME)).thenReturn(
                SipFactory.getInstance().createHeaderFactory().createCSeqHeader(2L, Request.BYE));
        when(registry.find(CALL_ID)).thenReturn(dialog);
        when(dialog.createRequest(Request.BYE)).thenReturn(byeFromDialog);

        PlayCommander commander = new PlayCommander(
                sipMessageBuilder, mock(SdpBuilder.class), sipSender,
                mock(TenantSipConfigProvider.class), mock(SipCommandEventPublisher.class), registry);

        commander.bye("34020000001320000001", "34020000001310000001",
                "10.0.0.9", 5060, "UDP", callIdHeader(), "from-tag", "to-tag", 2L);

        verify(sipSender).transmitInDialog(dialog, byeFromDialog);
        verify(registry).remove(CALL_ID);
        // 手工拼装的那条路不能再走，否则又回到被栈拒绝的老路
        verify(sipMessageBuilder, never()).buildByeRequest(
                anyString(), anyString(), anyString(), anyInt(), anyString(),
                any(), any(), anyString(), anyString(), anyLong());
        verify(sipSender, never()).transmitRequest(anyString(), any());
    }

    @Test
    void byeFallsBackToHandBuiltRequestWhenTheDialogIsGone() throws Exception {
        // 平台重启过，dialog 随进程消失；此时栈里也没有 dialog，手工拼装能发出去
        SipMessageBuilder sipMessageBuilder = mock(SipMessageBuilder.class);
        SIPSender sipSender = mock(SIPSender.class);
        SipDialogRegistry registry = mock(SipDialogRegistry.class);
        TenantSipConfigProvider configProvider = mock(TenantSipConfigProvider.class);
        TenantSipConfig tenantConfig = mock(TenantSipConfig.class);
        Request handBuilt = mock(Request.class);
        when(registry.find(CALL_ID)).thenReturn(null);
        when(configProvider.resolve()).thenReturn(tenantConfig);
        when(tenantConfig.getEffectiveHost()).thenReturn("10.0.0.1");
        when(sipMessageBuilder.buildByeRequest(
                anyString(), anyString(), anyString(), anyInt(), anyString(),
                any(), any(), anyString(), anyString(), anyLong())).thenReturn(handBuilt);

        PlayCommander commander = new PlayCommander(
                sipMessageBuilder, mock(SdpBuilder.class), sipSender,
                configProvider, mock(SipCommandEventPublisher.class), registry);

        commander.bye("34020000001320000001", "34020000001310000001",
                "10.0.0.9", 5060, "UDP", callIdHeader(), "from-tag", "to-tag", 2L);

        verify(sipSender).transmitRequest(eq("10.0.0.1"), eq(handBuilt));
        verify(sipSender, never()).transmitInDialog(any(), any());
    }

    private CallIdHeader callIdHeader() {
        CallIdHeader callId = mock(CallIdHeader.class);
        when(callId.getCallId()).thenReturn(CALL_ID);
        return callId;
    }
}
