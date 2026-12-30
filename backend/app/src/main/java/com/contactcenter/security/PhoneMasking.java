package com.contactcenter.security;

/** Masks phone numbers for log output. */
public final class PhoneMasking {

    private PhoneMasking() {
    }

    /** Keeps the last 4 digits, e.g. {@code +*******5678}; {@code ****} for a missing or very short value. */
    public static String mask(String phone) {
        if (phone == null || phone.length() <= 4) {
            return "****";
        }
        return phone.substring(0, phone.length() - 4).replaceAll("\\d", "*")
                + phone.substring(phone.length() - 4);
    }
}
