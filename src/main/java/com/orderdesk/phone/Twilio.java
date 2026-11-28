package com.orderdesk.phone;

import com.orderdesk.config.AppSettings;

/** The Twilio REST calls Order Desk makes. Tests replace it, so nothing is sent. */
public interface Twilio {
    /** Sends a text from the shop's number. Returns Twilio's message id. */
    String sendSms(AppSettings.Twilio cfg, String to, String body);

    /** Replaces what a live call is doing with new TwiML, such as dialling the desk phone. */
    void redirect(AppSettings.Twilio cfg, String callSid, String twiml);
}
