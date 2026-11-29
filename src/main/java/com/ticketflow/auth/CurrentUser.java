package com.ticketflow.auth;

import com.ticketflow.user.Role;

public record CurrentUser(long id, Role role) {
}
