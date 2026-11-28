package com.orderdesk.order;

/** Phone numbers in E.164 form, such as +15550100200, so the same caller is always the same customer. */
public final class Phones {
    private Phones() {}

    /** Null for a blank number; throws for one that can't be a phone number. */
    public static String normalize(String raw, String callingCode) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        boolean plus = s.startsWith("+");
        String digits = s.replaceAll("\\D", "");
        if (!plus && digits.startsWith("00")) {
            plus = true;
            digits = digits.substring(2);
        }
        if (!plus) {
            if (digits.length() == 11 && digits.startsWith("0") && !"1".equals(callingCode)) {
                // National format with a trunk zero, as in India or the UK.
                digits = callingCode + digits.substring(1);
            } else if (digits.length() <= 10) {
                digits = callingCode + digits;
            }
        }
        if (digits.length() < 8 || digits.length() > 15) {
            throw new IllegalArgumentException("\"" + raw.trim() + "\" doesn't look like a phone number.");
        }
        return "+" + digits;
    }
}
