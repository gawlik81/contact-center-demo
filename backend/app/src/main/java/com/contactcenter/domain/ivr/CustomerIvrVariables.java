package com.contactcenter.domain.ivr;

import com.contactcenter.domain.customer.Customer;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Data of the calling customer as IVR session variables {@code customer_*}, including
 * {@code customer_custom_<key>} for the scalar entries of {@code custom_fields}. Personal data: never logged nor
 * published ({@link IvrSessionData#isSensitiveVariable}). The fixed names are always set, empty when there is no
 * data; any other unresolved {@code ${customer_...}} resolves to empty text, so no placeholder is read to the caller.
 * A variable the tree sets itself (SET, COLLECT_DTMF) replaces these.
 */
final class CustomerIvrVariables {

    static final String PREFIX = "customer_";
    static final String CUSTOM_PREFIX = "customer_custom_";
    static final String FIRST_NAME = "customer_first_name";
    static final String LAST_NAME = "customer_last_name";
    static final String PHONE = "customer_phone";
    static final String EMAIL = "customer_email";
    static final String EXTERNAL_ID = "customer_external_id";
    static final List<String> NAMES = List.of(FIRST_NAME, LAST_NAME, PHONE, EMAIL, EXTERNAL_ID);
    static final int MAX_VALUE = 500;
    static final int MAX_CUSTOM_FIELDS = 50;
    static final int MAX_CUSTOM_KEY = 100;

    private CustomerIvrVariables() {
    }

    /**
     * @param customer     the customer of the call, null when unknown
     * @param callerNumber number of the caller, preferred when it is one of the customer's numbers
     */
    static void apply(IvrSessionData session, Customer customer, String callerNumber) {
        Map<String, String> values = new LinkedHashMap<>();
        NAMES.forEach(name -> values.put(name, ""));
        if (customer != null) {
            values.put(FIRST_NAME, customer.getFirstName());
            values.put(LAST_NAME, customer.getLastName());
            values.put(PHONE, callerNumber != null && customer.getPhone() != null
                    && customer.getPhone().contains(callerNumber) ? callerNumber : first(customer.getPhone()));
            values.put(EMAIL, first(customer.getEmail()));
            values.put(EXTERNAL_ID, customer.getExternalId());
            putCustomFields(values, customer.getCustomFields());
        }
        values.forEach((name, value) -> session.setCustomerDataVariable(name,
                BotIvrVariables.truncate(BotIvrVariables.sanitize(value), MAX_VALUE)));
    }

    /** Scalar entries only, in key order so that the same ones are kept when there are too many. */
    private static void putCustomFields(Map<String, String> values, Map<String, Object> customFields) {
        if (customFields == null) {
            return;
        }
        new TreeMap<>(customFields).entrySet().stream()
                .filter(field -> isUsableKey(field.getKey()) && isScalar(field.getValue()))
                .limit(MAX_CUSTOM_FIELDS)
                .forEach(field -> values.put(CUSTOM_PREFIX + field.getKey(), text(field.getValue())));
    }

    private static boolean isUsableKey(String key) {
        return !key.isBlank() && key.length() <= MAX_CUSTOM_KEY
                && key.chars().noneMatch(c -> c == '$' || c == '{' || c == '}');
    }

    private static boolean isScalar(Object value) {
        return value instanceof String || value instanceof Number || value instanceof Boolean;
    }

    private static String text(Object value) {
        // 1.0E7 would be read out as such
        return value instanceof Double || value instanceof Float
                ? new BigDecimal(value.toString()).toPlainString() : value.toString();
    }

    private static String first(List<String> values) {
        return values == null ? null
                : values.stream().filter(Objects::nonNull).filter(v -> !v.isBlank()).findFirst().orElse(null);
    }
}
