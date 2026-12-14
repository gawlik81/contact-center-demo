package com.contactcenter.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Map;
import java.util.TreeMap;

/**
 * Central guard for the {@code page} / {@code size} query parameters of GET endpoints (BE-295).
 *
 * <p>Many list endpoints take {@code @RequestParam int page, int size} and pass them to native SQL
 * ({@code OFFSET page * size}) or to {@code PageRequest.of}. A negative page used to reach PostgreSQL
 * ("OFFSET must not be negative", SQLSTATE 2201X), which Spring translates to a
 * {@code DataIntegrityViolationException} and the global handler answered 409 instead of 400
 * ({@code PageRequest.of} would give an {@code IllegalArgumentException}, i.e. 500). Validating once, before the
 * controller, gives every paged endpoint the same 400 problem+json.
 *
 * <p>Deliberately NOT checked here: an upper bound for {@code size} (endpoints differ: some clamp, some declare
 * {@code @Max}) and non-numeric values (left to Spring's type conversion, which already yields 400).
 */
public class PagingParamsInterceptor implements HandlerInterceptor {

    /**
     * Approximation of the page size used by most endpoints when {@code size} is absent, only for the
     * overflow guard. Endpoints with a larger default (e.g. 50) use overflow-safe paths themselves.
     */
    private static final int DEFAULT_SIZE = 20;
    static final String PAGE = "page";
    static final String SIZE = "size";
    static final String PAGE_MESSAGE = "must be greater than or equal to 0";
    static final String PAGE_OVERFLOW_MESSAGE = "page * size is too large";
    static final String SIZE_MESSAGE = "must be greater than or equal to 1";

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!"GET".equals(request.getMethod()) || !(handler instanceof HandlerMethod)) {
            return true;
        }
        Map<String, String> errors = new TreeMap<>();
        if (violates(request.getParameterValues(PAGE), 0)) {
            errors.put(PAGE, PAGE_MESSAGE);
        } else if (overflows(request.getParameterValues(PAGE), request.getParameterValues(SIZE))) {
            errors.put(PAGE, PAGE_OVERFLOW_MESSAGE);
        }
        if (violates(request.getParameterValues(SIZE), 1)) {
            errors.put(SIZE, SIZE_MESSAGE);
        }
        if (!errors.isEmpty()) {
            throw new InvalidPagingParametersException(errors);
        }
        return true;
    }

    /**
     * True when {@code page * size} does not fit in an int (the offset would wrap to a negative value in
     * {@code int} arithmetic). Size defaults to 20 when absent; invalid sizes are reported separately.
     */
    private static boolean overflows(String[] pages, String[] sizes) {
        if (pages == null) {
            return false;
        }
        for (String rawPage : pages) {
            Integer page = parse(rawPage);
            if (page == null || page < 0) {
                continue;
            }
            if (sizes == null) {
                if ((long) page * DEFAULT_SIZE > Integer.MAX_VALUE) {
                    return true;
                }
                continue;
            }
            for (String rawSize : sizes) {
                Integer size = parse(rawSize);
                if (size != null && size >= 1 && (long) page * size > Integer.MAX_VALUE) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Integer parse(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean violates(String[] values, int minimum) {
        if (values == null) {
            return false;
        }
        for (String raw : values) {
            if (raw == null) {
                continue;
            }
            try {
                if (Integer.parseInt(raw.trim()) < minimum) {
                    return true;
                }
            } catch (NumberFormatException ignored) {
                // not an int: Spring's conversion reports it (400 invalid-parameter-type)
            }
        }
        return false;
    }
}
