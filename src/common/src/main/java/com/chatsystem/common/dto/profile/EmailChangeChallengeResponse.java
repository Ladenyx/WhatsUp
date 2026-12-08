package com.chatsystem.common.dto.profile;

import java.time.Instant;

public record EmailChangeChallengeResponse(String maskedEmail, Instant codeExpiresAt, Instant resendAvailableAt) {}
