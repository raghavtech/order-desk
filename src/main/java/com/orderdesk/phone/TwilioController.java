package com.orderdesk.phone;

import com.orderdesk.call.CallService;
import com.orderdesk.call.VoiceClient;
import com.orderdesk.config.AppSettings;
import com.orderdesk.config.SettingsService;
import com.orderdesk.db.Audit;
import com.orderdesk.db.Locations;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * Twilio's webhooks: a call coming in, the desk phone's answer after a handoff, and texts to the shop's number.
 * Each request must carry Twilio's signature for the shop's auth token, or it's refused.
 */
@RestController
@RequestMapping("/twilio")
public class TwilioController {
    private static final Logger log = LoggerFactory.getLogger(TwilioController.class);

    private final Locations locations;
    private final SettingsService settings;
    private final MediaStreams streams;
    private final CallService calls;
    private final VoiceClient voice;
    private final SmsService sms;
    private final Audit audit;

    public TwilioController(Locations locations, SettingsService settings, MediaStreams streams, CallService calls, VoiceClient voice,
                            SmsService sms, Audit audit) {
        this.locations = locations;
        this.settings = settings;
        this.streams = streams;
        this.calls = calls;
        this.voice = voice;
        this.sms = sms;
        this.audit = audit;
    }

    /**
     * A call to the shop's number. The assistant answers if it can; otherwise the call rings straight through to the
     * desk phone, so a call is never lost because the assistant is down or busy.
     */
    @PostMapping(value = "/voice", produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> voice(HttpServletRequest req) {
        Checked c = check(req);
        if (c.refusal != null) {
            return c.refusal;
        }
        AppSettings cfg = settings.get(c.locationId);
        String callSid = c.params.getOrDefault("CallSid", "");
        String from = c.params.getOrDefault("From", "");
        String why = !cfg.phone.assistant ? "the assistant is turned off"
                : !voice.available(cfg.phone) ? "the voice service isn't running"
                : calls.livePhoneCalls(c.locationId) >= cfg.twilio.maxCalls ? "the assistant is on " + cfg.twilio.maxCalls + " calls already"
                : null;
        if (why != null) {
            log.info("Call {} rings through to the desk phone: {}", callSid, why);
            audit.log(c.locationId, null, "call.ring-through", from, why);
            return xml(ringThrough(cfg));
        }
        String token = streams.ticket(c.locationId, callSid, from);
        String wss = cfg.twilio.publicUrl.replaceFirst("^https://", "wss://") + "/twilio/media";
        return xml("<Response><Connect><Stream url=\"" + CallServiceXml.esc(wss) + "\">"
                + "<Parameter name=\"token\" value=\"" + token + "\"/></Stream></Connect><Hangup/></Response>");
    }

    static String ringThrough(AppSettings cfg) {
        if (!cfg.twilio.transferNumber.isBlank()) {
            return "<Response><Dial timeout=\"25\">" + CallServiceXml.esc(cfg.twilio.transferNumber) + "</Dial></Response>";
        }
        return "<Response><Say voice=\"alice\">Sorry, we can't take your call right now. Please call back in a few minutes.</Say><Hangup/></Response>";
    }

    /** Twilio's report after ringing the desk phone for a handed-off call. */
    @PostMapping(value = "/dial-done", produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> dialDone(HttpServletRequest req) {
        Checked c = check(req);
        if (c.refusal != null) {
            return c.refusal;
        }
        String callId = req.getParameter("call");
        boolean answered = "completed".equals(c.params.get("DialCallStatus")) || "answered".equals(c.params.get("DialCallStatus"));
        return xml(callId == null ? "<Response><Hangup/></Response>" : calls.dialDone(callId, answered));
    }

    /** A text to the shop's number: STOP and START are honoured; anything else gets a short reply. */
    @PostMapping(value = "/sms", produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> sms(HttpServletRequest req) {
        Checked c = check(req);
        if (c.refusal != null) {
            return c.refusal;
        }
        String reply = sms.inbound(c.locationId, c.params.getOrDefault("From", ""), c.params.getOrDefault("Body", ""));
        return xml(reply == null ? "<Response/>" : "<Response><Message>" + CallServiceXml.esc(reply) + "</Message></Response>");
    }

    private record Checked(String locationId, Map<String, String> params, ResponseEntity<String> refusal) {}

    /** The request's POST parameters, if Twilio really sent it for this shop. */
    private Checked check(HttpServletRequest req) {
        var loc = locations.primary().orElse(null);
        if (loc == null) {
            return new Checked(null, Map.of(), ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(""));
        }
        AppSettings cfg = settings.get(loc.id());
        if (!cfg.twilio.enabled) {
            return new Checked(loc.id(), Map.of(), ResponseEntity.status(HttpStatus.NOT_FOUND).body(""));
        }
        // Form fields only: the query string is part of the signed URL, not of the parameters.
        Map<String, String> params = new HashMap<>();
        String query = req.getQueryString();
        java.util.Set<String> inQuery = new java.util.HashSet<>();
        if (query != null) {
            for (String kv : query.split("&")) {
                inQuery.add(java.net.URLDecoder.decode(kv.split("=", 2)[0], java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        req.getParameterMap().forEach((k, v) -> {
            if (!inQuery.contains(k) && v.length > 0) {
                params.put(k, v[0]);
            }
        });
        String url = cfg.twilio.publicUrl + req.getRequestURI() + (query == null ? "" : "?" + query);
        if (!TwilioSignature.valid(cfg.twilio.authToken, url, params, req.getHeader("X-Twilio-Signature"))) {
            log.warn("Refused a Twilio webhook with a bad signature for {}", url);
            return new Checked(loc.id(), params, ResponseEntity.status(HttpStatus.FORBIDDEN).body(""));
        }
        return new Checked(loc.id(), params, null);
    }

    private static ResponseEntity<String> xml(String body) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_XML).body("<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + body);
    }

    /** XML escaping for TwiML. */
    static final class CallServiceXml {
        static String esc(String s) {
            return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
        }
    }
}
