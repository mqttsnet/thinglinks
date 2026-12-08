package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.utils.gb28181.DirectSipUriNormalizer;
import gov.nist.javax.sip.message.SIPRequest;
import org.springframework.stereotype.Component;

import javax.sip.address.SipURI;
import javax.sip.header.*;
import javax.sip.message.Request;
import javax.sip.message.Response;
import java.util.Iterator;
import java.util.Objects;

/** Pure fail-closed validation of a device-originated in-dialog talk BYE. */
@Component
public class TalkByeRequestValidator {

    private static final long MAX_CSEQ = 4_294_967_295L;

    public ValidatedRemoteBye validate(SIPRequest request, TransportPeer trustedPeer,
                                       AudioBroadcastSession session) {
        if (request == null || session == null || !Request.BYE.equals(request.getMethod())) {
            throw invalid(ValidationError.MALFORMED);
        }
        SipTransportPeerValidator.ValidatedPeer peer;
        try {
            peer = SipTransportPeerValidator.validate(request,
                    new SipTransportPeerValidator.Endpoint(session.getRemoteSipHost(),
                            session.getRemoteSipPort(), session.getRemoteSipTransport()),
                    trustedPeer == null ? null : new SipTransportPeerValidator.TransportPeer(
                            trustedPeer.host(), trustedPeer.port(), trustedPeer.transport()));
        } catch (SipTransportPeerValidator.InvalidTransportPeerException invalidPeer) {
            throw invalid(ValidationError.INVALID_TRANSPORT_PEER);
        }
        requireNoBody(request);
        if (request.hasHeader(RouteHeader.NAME) || request.hasHeader(RecordRouteHeader.NAME)) {
            throw invalid(ValidationError.UNSUPPORTED_ROUTE);
        }

        CallIdHeader callId = one(request, CallIdHeader.NAME, CallIdHeader.class,
                ValidationError.MALFORMED);
        FromHeader from = one(request, FromHeader.NAME, FromHeader.class,
                ValidationError.MALFORMED);
        ToHeader to = one(request, ToHeader.NAME, ToHeader.class, ValidationError.MALFORMED);
        CSeqHeader cseq = one(request, CSeqHeader.NAME, CSeqHeader.class,
                ValidationError.MALFORMED);
        ViaHeader via = one(request, ViaHeader.NAME, ViaHeader.class,
                ValidationError.MALFORMED);
        MaxForwardsHeader maxForwards = one(request, MaxForwardsHeader.NAME,
                MaxForwardsHeader.class, ValidationError.MALFORMED);
        if (maxForwards.getMaxForwards() < 0 || maxForwards.getMaxForwards() > 255) {
            throw invalid(ValidationError.MALFORMED);
        }

        String fromUri = dialogUri(from, ValidationError.DIALOG_MISMATCH);
        String toUri = dialogUri(to, ValidationError.DIALOG_MISMATCH);
        String requestUri = request.getRequestURI() instanceof SipURI uri
                ? normalize(uri, ValidationError.DIALOG_MISMATCH)
                : fail(ValidationError.DIALOG_MISMATCH);
        if (!visibleAscii(callId.getCallId(), 256)
                || !Objects.equals(callId.getCallId(), session.getInviteCallId())
                || !Objects.equals(fromUri, session.getRemoteFromUri())
                || !Objects.equals(from.getTag(), session.getRemoteFromTag())
                || !Objects.equals(toUri, session.getLocalToUri())
                || !Objects.equals(to.getTag(), session.getLocalToTag())
                || !Objects.equals(requestUri, session.getLocalContactUri())) {
            throw invalid(ValidationError.DIALOG_MISMATCH);
        }

        if (!Request.BYE.equals(cseq.getMethod()) || cseq.getSeqNumber() <= 0L
                || cseq.getSeqNumber() > MAX_CSEQ) {
            throw invalid(ValidationError.INVALID_CSEQ);
        }
        validateViaBranch(via);
        validateOptionalContact(request, session.getRemoteContactUri());
        return new ValidatedRemoteBye(callId.getCallId(), fromUri, from.getTag(), toUri,
                to.getTag(), requestUri, session.getRemoteContactUri(), peer.host(), peer.port(),
                peer.transport(), cseq.getSeqNumber());
    }

    private static void requireNoBody(SIPRequest request) {
        byte[] raw = request.getRawContent();
        if (raw != null && raw.length != 0) throw invalid(ValidationError.MALFORMED);
        ContentLengthHeader length = (ContentLengthHeader) request.getHeader(ContentLengthHeader.NAME);
        if (length != null && length.getContentLength() != 0) {
            throw invalid(ValidationError.MALFORMED);
        }
    }

    private static void validateOptionalContact(SIPRequest request, String frozenTarget) {
        int count = count(request, ContactHeader.NAME);
        if (count == 0) return;
        if (count != 1) throw invalid(ValidationError.MALFORMED);
        ContactHeader contact = (ContactHeader) request.getHeader(ContactHeader.NAME);
        if (contact == null || contact.isWildCard() || contact.getAddress() == null
                || !(contact.getAddress().getURI() instanceof SipURI uri)
                || !Objects.equals(normalize(uri, ValidationError.DIALOG_MISMATCH), frozenTarget)) {
            throw invalid(ValidationError.DIALOG_MISMATCH);
        }
    }

    private static void validateViaBranch(ViaHeader via) {
        if (!visibleAscii(via.getBranch(), 128) || !via.getBranch().startsWith("z9hG4bK")) {
            throw invalid(ValidationError.MALFORMED);
        }
    }

    private static String dialogUri(HeaderAddress header, ValidationError error) {
        if (header == null || header.getAddress() == null
                || !(header.getAddress().getURI() instanceof SipURI uri)) throw invalid(error);
        return normalize(uri, error);
    }

    private static String normalize(SipURI uri, ValidationError error) {
        try {
            return DirectSipUriNormalizer.normalize(uri, uri.getUser());
        } catch (RuntimeException malformed) {
            throw invalid(error);
        }
    }

    private static <T extends Header> T one(SIPRequest request, String name, Class<T> type,
                                            ValidationError error) {
        if (count(request, name) != 1) throw invalid(error);
        Header header = (Header) request.getHeader(name);
        if (!type.isInstance(header)) throw invalid(error);
        return type.cast(header);
    }

    private static int count(SIPRequest request, String name) {
        int count = 0;
        Iterator<?> headers = request.getHeaders(name);
        while (headers.hasNext()) {
            headers.next();
            if (++count > 1) break;
        }
        return count;
    }

    private static String fail(ValidationError error) {
        throw invalid(error);
    }

    private static boolean visibleAscii(String value, int max) {
        if (value == null || value.isEmpty() || value.length() > max) return false;
        for (int index = 0; index < value.length(); index++) {
            char c = value.charAt(index);
            if (c < 0x21 || c > 0x7e) return false;
        }
        return true;
    }

    private static TalkByeValidationException invalid(ValidationError error) {
        return new TalkByeValidationException(error);
    }

    public record TransportPeer(String host, int port, String transport) {
    }

    public record ValidatedRemoteBye(String inviteCallId, String remoteFromUri,
                                     String remoteFromTag, String localToUri, String localToTag,
                                     String requestUri, String remoteContactUri,
                                     String remoteSipHost, int remoteSipPort,
                                     String remoteSipTransport, long cseq) {
    }

    public enum ValidationError {
        MALFORMED(Response.BAD_REQUEST),
        UNSUPPORTED_ROUTE(Response.BAD_REQUEST),
        INVALID_TRANSPORT_PEER(Response.BAD_REQUEST),
        DIALOG_MISMATCH(Response.CALL_OR_TRANSACTION_DOES_NOT_EXIST),
        INVALID_CSEQ(Response.CALL_OR_TRANSACTION_DOES_NOT_EXIST);

        private final int statusCode;

        ValidationError(int statusCode) { this.statusCode = statusCode; }
        public int statusCode() { return statusCode; }
    }

    public static final class TalkByeValidationException extends IllegalArgumentException {
        private final ValidationError error;
        private TalkByeValidationException(ValidationError error) {
            super("talk BYE validation failed: " + error.name());
            this.error = error;
        }
        public ValidationError error() { return error; }
        public int statusCode() { return error.statusCode(); }
    }
}
