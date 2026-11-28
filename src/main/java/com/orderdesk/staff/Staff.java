package com.orderdesk.staff;

/** A staff account, as shown to the app. The password hash never leaves {@link StaffRepository}. */
public record Staff(String id, String locationId, String username, String name, Role role, boolean active,
                    long createdAt, long updatedAt) {}
