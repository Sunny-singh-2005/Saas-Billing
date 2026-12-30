package com.saas.common.security;

import java.util.UUID;

public record AuthUser(UUID userId, UUID tenantId, String email, String role) {
}
