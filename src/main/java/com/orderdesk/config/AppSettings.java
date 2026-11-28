package com.orderdesk.config;

import com.orderdesk.staff.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

/**
 * A shop's settings. Fields carry their defaults, so a settings document written by an older version keeps working
 * when new options appear. Instances are replaced whole, never changed in place. Only the owner can change them.
 */
public class AppSettings {
    @Valid @NotNull public Business business = new Business();
    @Valid @NotNull public Languages languages = new Languages();
    @Valid @NotNull public Recording recording = new Recording();
    @Valid @NotNull public Transcripts transcripts = new Transcripts();
    @Valid @NotNull public Kitchen kitchen = new Kitchen();
    @Valid @NotNull public Ollama ollama = new Ollama();
    @Valid @NotNull public Phone phone = new Phone();
    @Valid @NotNull public Twilio twilio = new Twilio();
    @Valid @NotNull public Assistant assistant = new Assistant();
    @Valid @NotNull public Hours hours = new Hours();

    public static class Business {
        /** Kept in step with the location's name. */
        @NotNull public String name = "";
        @NotNull public String phone = "";
        @NotNull public String address = "";
        /** An IANA time zone such as America/Chicago. Blank uses the server's. */
        @NotNull public String timeZone = "";
        /** ISO 4217 code. Prices are stored in the currency's minor unit (cents). */
        @NotNull public String currency = "USD";
        @DecimalMin("0") @DecimalMax("30") public double taxRatePercent = 0;
        /** The country calling code for phone numbers given without one, such as 1 for the US or 91 for India. */
        @NotNull public String callingCode = "1";
    }

    /**
     * How much the kitchen can make, for honest pickup times. The day is cut into 15-minute slots, and each slot
     * holds this many minutes of prep work: for example 3 cooks × 15 minutes × 0.8 = 36.
     */
    public static class Kitchen {
        @Min(5) @Max(600) public int slotCapacityMinutes = 36;
        /** Added to every order's prep time for bagging and checking. */
        @Min(0) @Max(30) public int packingMinutes = 3;
        /** Ready orders not collected after this long are flagged on the board. */
        @Min(10) @Max(480) public int uncollectedAfterMinutes = 60;
    }

    /** The languages the phone assistant speaks. Callers are answered in the one they use. */
    public static class Languages {
        @NotNull public List<String> enabled = new ArrayList<>(Language.READY);
        /** The language of the greeting, before the caller has said anything. */
        @NotNull public String greeting = "en";
    }

    /**
     * Call audio. Recording is announced at the start of every call. Audio never leaves the shop server, and old
     * files are deleted every night.
     */
    public static class Recording {
        public boolean enabled = true;
        @Min(1) @Max(365) public int audioRetentionDays = 7;
        /** Where audio files go. Blank means the recordings folder inside the data folder. */
        @NotNull public String storageDir = "";
        /** Who may play recordings back. The owner always can. */
        @NotNull public List<Role> playbackRoles = new ArrayList<>(List.of(Role.OWNER));
    }

    /** Call transcripts, kept in the interaction records. */
    public static class Transcripts {
        @Min(1) @Max(3650) public int retentionDays = 30;
    }

    /** How the phone assistant comes across: the owner's choices. */
    public enum Tone { WARM, PROFESSIONAL, BRIEF }

    /**
     * The phone assistant's persona and its own words. The texts are per language code; a blank one uses the built-in
     * sentence, and one in English is never read to a caller who chose Telugu or Tamil.
     */
    public static class Assistant {
        /** The name it introduces itself with. Blank: "the automated assistant". */
        @NotNull @Size(max = 30) public String name = "";
        @NotNull public Tone tone = Tone.PROFESSIONAL;
        /** In place of "Thanks for calling {shop}." The recording notice always follows. */
        @NotNull public Map<String, String> greeting = new LinkedHashMap<>();
        /** In place of "Thanks for calling {shop}. Goodbye!" */
        @NotNull public Map<String, String> goodbye = new LinkedHashMap<>();
        /** Said outside opening hours, before hanging up. {opens} is when the shop next opens. */
        @NotNull public Map<String, String> closed = new LinkedHashMap<>();
        /** Mention today's specials in the greeting. */
        public boolean specialsInGreeting = true;
        /** Added to the language model's instructions (it's asked only when the menu parser can't follow a caller). */
        @NotNull @Size(max = 1000) public String instructions = "";
    }

    /** Opening hours. When on, calls outside them hear the closed message and the call ends. */
    public static class Hours {
        public boolean enabled = false;
        /** Monday to Sunday. */
        @NotNull @Valid public List<Day> week = new ArrayList<>(java.util.stream.IntStream.range(0, 7).mapToObj(i -> new Day()).toList());
    }

    /** One day's hours, "HH:mm". A closing time at or before the opening time means after midnight. */
    public static class Day {
        public boolean closed = false;
        @NotNull public String open = "11:00";
        @NotNull public String close = "22:00";
    }

    /** The phone assistant. */
    public static class Phone {
        /** The voices picked by listening tests: Maya for Telugu, Rasa (male) for Tamil. */
        public static final java.util.Map<String, String> DEFAULT_VOICES = java.util.Map.of("te", "te_IN-maya-medium", "ta", "ta_IN-rasa_male-medium");

        /** Off sends every call straight to staff. */
        public boolean assistant = true;
        /** How long a handed-off call waits for someone before a callback is promised. */
        @Min(10) @Max(300) public int handoffWaitSeconds = 30;
        /** The local voice service (speech recognition and speech). It must run on this machine. */
        @NotNull public String voiceUrl = "http://127.0.0.1:8587";
        /** The English voice. */
        @NotNull public String voice = "af_heart";
        /** The voice for each other language, by language code. */
        @NotNull public java.util.Map<String, String> voices = new java.util.LinkedHashMap<>(DEFAULT_VOICES);
        @DecimalMin("0.7") @DecimalMax("1.4") public double voiceSpeed = 1.0;
        /**
         * Below this speech-recognition confidence (average log probability per word, about -0.2 when clear), the
         * caller is asked to say it again rather than acted on.
         */
        @DecimalMin("-3") @DecimalMax("0") public double minConfidence = -1.0;
    }

    /**
     * The phone line, through Twilio. Twilio reaches the shop server through a tunnel or reverse proxy at the public
     * address; only the /twilio paths answer there.
     */
    public static class Twilio {
        public boolean enabled = false;
        @NotNull public String accountSid = "";
        /** Kept in the database; shown masked, and kept as is when a masked value is saved back. */
        @NotNull public String authToken = "";
        /** The shop's Twilio number, E.164. Texts come from it. */
        @NotNull public String phoneNumber = "";
        /** Where Twilio reaches this server, such as https://spice-route.example.com. */
        @NotNull public String publicUrl = "";
        /** The desk phone. Calls handed to a person ring here; if the assistant can't answer, calls ring straight through. */
        @NotNull public String transferNumber = "";
        @Min(1) @Max(20) public int maxCalls = 3;
        /** Text the customer when their order is ready. */
        public boolean readyText = true;
    }

    public static class Ollama {
        @NotNull public String baseUrl = "http://127.0.0.1:11434";
        /** Asked only when the menu parser can't account for what a caller said: about 1 turn in 50. */
        @NotNull public String chatModel = "llama3.2:3b";
        /** How long a call waits for the model before saying it didn't catch that. */
        @Min(1) @Max(30) public int timeoutSeconds = 4;
        @NotNull public String embeddingModel = "nomic-embed-text";
    }
}
