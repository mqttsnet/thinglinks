package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.utils.gb28181.DirectSipUriNormalizer;
import gov.nist.javax.sip.message.SIPRequest;
import org.springframework.stereotype.Component;

import javax.sip.address.SipURI;
import javax.sip.header.*;
import javax.sip.message.Request;
import java.util.Iterator;
import java.util.Objects;

/** Fail-closed validator for the ACK that completes a frozen device talk dialog. */
@Component
public class TalkAckRequestValidator {

    public AudioBroadcastManager.AckBinding validate(SIPRequest request, TransportPeer trustedPeer,
                                                      AudioBroadcastSession session) {
        if (request == null || session == null || !Request.ACK.equals(request.getMethod())) throw invalid();
        try {
            SipTransportPeerValidator.validate(request,
                    new SipTransportPeerValidator.Endpoint(session.getRemoteSipHost(),
                            session.getRemoteSipPort(), session.getRemoteSipTransport()),
                    trustedPeer == null ? null : new SipTransportPeerValidator.TransportPeer(
                            trustedPeer.host(), trustedPeer.port(), trustedPeer.transport()));
        } catch (RuntimeException rejected) {
            throw invalid();
        }
        byte[] body = request.getRawContent();
        ContentLengthHeader length = (ContentLengthHeader) request.getHeader(ContentLengthHeader.NAME);
        if ((body != null && body.length != 0) || (length != null && length.getContentLength() != 0)
                || request.hasHeader(RouteHeader.NAME) || request.hasHeader(RecordRouteHeader.NAME)) throw invalid();

        CallIdHeader callId = one(request, CallIdHeader.NAME, CallIdHeader.class);
        FromHeader from = one(request, FromHeader.NAME, FromHeader.class);
        ToHeader to = one(request, ToHeader.NAME, ToHeader.class);
        CSeqHeader cseq = one(request, CSeqHeader.NAME, CSeqHeader.class);
        ViaHeader via = one(request, ViaHeader.NAME, ViaHeader.class);
        MaxForwardsHeader maxForwards = one(
                request, MaxForwardsHeader.NAME, MaxForwardsHeader.class);
        String fromUri = uri(from);
        String toUri = uri(to);
        String requestUri = request.getRequestURI() instanceof SipURI sipUri
                ? normalize(sipUri) : fail();
        if (!Objects.equals(callId.getCallId(), session.getInviteCallId())
                || !Objects.equals(fromUri, session.getRemoteFromUri())
                || !Objects.equals(from.getTag(), session.getRemoteFromTag())
                || !Objects.equals(toUri, session.getLocalToUri())
                || !Objects.equals(to.getTag(), session.getLocalToTag())
                || !Objects.equals(requestUri, session.getLocalContactUri())
                || maxForwards.getMaxForwards() < 0 || maxForwards.getMaxForwards() > 255
                || !Request.ACK.equals(cseq.getMethod())
                || cseq.getSeqNumber() != session.getOriginalInviteCseq()
                || via.getBranch() == null || !via.getBranch().startsWith("z9hG4bK")) throw invalid();
        return new AudioBroadcastManager.AckBinding(callId.getCallId(), from.getTag(), to.getTag(),
                cseq.getSeqNumber(), session.getRemoteSipHost(), session.getRemoteSipPort(),
                session.getRemoteSipTransport());
    }

    private static String uri(HeaderAddress header) {
        if (header == null || header.getAddress() == null
                || !(header.getAddress().getURI() instanceof SipURI uri)) return fail();
        return normalize(uri);
    }

    private static String normalize(SipURI uri) {
        try { return DirectSipUriNormalizer.normalize(uri, uri.getUser()); }
        catch (RuntimeException malformed) { return fail(); }
    }

    private static <T extends Header> T one(SIPRequest request, String name, Class<T> type) {
        int count = 0;
        Iterator<?> headers = request.getHeaders(name);
        while (headers.hasNext()) { headers.next(); count++; }
        Header header = (Header) request.getHeader(name);
        if (count != 1 || !type.isInstance(header)) throw invalid();
        return type.cast(header);
    }

    private static String fail() { throw invalid(); }
    private static TalkAckValidationException invalid() { return new TalkAckValidationException(); }

    public record TransportPeer(String host, int port, String transport) {}
    public static final class TalkAckValidationException extends IllegalArgumentException {
        private TalkAckValidationException() { super("talk ACK validation failed"); }
    }
}
