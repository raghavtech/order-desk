package com.orderdesk.db;

import java.security.SecureRandom;
import java.util.HexFormat;

/** Random record ids: 16 bytes as hex, with a short prefix that says what the record is, such as "stf_". */
public final class Ids {
    private static final SecureRandom RANDOM = new SecureRandom();

    private Ids() {}

    public static String next(String prefix) {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return prefix + "_" + HexFormat.of().formatHex(b);
    }
}
