package com.mqttsnet.thinglinks.video.gb28181.cmd;

import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import org.junit.jupiter.api.Test;

import javax.sip.header.*;
import javax.sip.message.Request;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class SipMessageBuilderDeviceTalkByeTest {

    @Test
    void buildsExactFrozenDialogByeWithoutMutableConfigOrBody() throws Exception {
        for (String localHost : new String[]{"192.0.2.20", "2001:db8::20"}) {
            String remoteHost = localHost.indexOf(':') >= 0 ? "2001:db8::10" : "192.0.2.10";
            AudioBroadcastSession session = prepared(localHost, remoteHost);

            Request bye = new SipMessageBuilder(null).buildDeviceTalkByeRequest(session);

            assertEquals(Request.BYE, bye.getMethod());
            assertEquals(session.getRemoteContactUri(), bye.getRequestURI().toString());
            FromHeader from = (FromHeader) bye.getHeader(FromHeader.NAME);
            ToHeader to = (ToHeader) bye.getHeader(ToHeader.NAME);
            assertEquals(session.getLocalToUri(), from.getAddress().getURI().toString());
            assertEquals(session.getLocalToTag(), from.getTag());
            assertEquals(session.getRemoteFromUri(), to.getAddress().getURI().toString());
            assertEquals(session.getRemoteFromTag(), to.getTag());
            assertEquals(session.getInviteCallId(), ((CallIdHeader) bye.getHeader(CallIdHeader.NAME)).getCallId());
            assertEquals(session.getLocalByeCseq(), ((CSeqHeader) bye.getHeader(CSeqHeader.NAME)).getSeqNumber());
            ViaHeader via = (ViaHeader) bye.getHeader(ViaHeader.NAME);
            assertEquals(session.getLocalSipHost(), via.getHost().replace("[", "").replace("]", ""));
            assertEquals(session.getLocalSipPort(), via.getPort());
            assertEquals(session.getLocalSipTransport().toLowerCase(Locale.ROOT),
                    via.getTransport().toLowerCase(Locale.ROOT));
            assertEquals(session.getLocalByeBranch(), via.getBranch());
            assertEquals(70, ((MaxForwardsHeader) bye.getHeader(MaxForwardsHeader.NAME)).getMaxForwards());
            assertNull(bye.getHeader(RouteHeader.NAME));
            assertNull(bye.getHeader(ContactHeader.NAME));
            assertNull(bye.getRawContent());
        }
    }

    @Test
    void rejectsUnpreparedOrDispatchedScalarDrift() {
        AudioBroadcastSession unprepared = prepared("192.0.2.20", "192.0.2.10");
        unprepared.setLocalByePrepared(false);
        assertThrows(IllegalArgumentException.class,
                () -> new SipMessageBuilder(null).buildDeviceTalkByeRequest(unprepared));
    }

    private static AudioBroadcastSession prepared(String localHost, String remoteHost) {
        return AudioBroadcastSession.builder()
                .inviteCallId("talk-call-1")
                .remoteContactUri("sip:34020000001370000001@" + bracket(remoteHost) + ":5060;transport=udp")
                .remoteFromUri("sip:34020000001370000001@3402000000")
                .remoteFromTag("remote-tag")
                .localToUri("sip:34020000002000000001@3402000000")
                .localToTag("local-tag")
                .localSipHost(localHost).localSipPort(5070).localSipTransport("UDP")
                .localDialogCseq(2L).localByeCseq(2L)
                .localByeBranch("z9hG4bK-frozen-branch")
                .localByePrepared(true).build();
    }

    private static String bracket(String host) {
        return host.indexOf(':') >= 0 ? '[' + host + ']' : host;
    }
}
