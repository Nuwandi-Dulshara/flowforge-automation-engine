package com.flowforge.security;

import java.util.UUID;

public record AccountPrincipal(UUID userId, UUID familyId) {}
