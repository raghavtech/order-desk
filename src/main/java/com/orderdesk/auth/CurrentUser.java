package com.orderdesk.auth;

import com.orderdesk.staff.Staff;
import org.springframework.http.HttpStatus;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

/** The signed-in staff member for the current request, set by {@link AuthFilter}. */
public final class CurrentUser {
    private CurrentUser() {}

    public static Staff get() {
        var attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        Staff s = attrs == null ? null : (Staff) attrs.getRequest().getAttribute(AuthFilter.USER);
        if (s == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in.");
        }
        return s;
    }
}
