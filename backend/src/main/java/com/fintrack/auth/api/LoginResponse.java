package com.fintrack.auth.api;

import io.swagger.v3.oas.annotations.media.Schema;

/** O access token; o refresh nunca vai no corpo. */
@Schema(name = "LoginResponse")
record LoginResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "openapi.login.accessToken")
        String accessToken,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "openapi.login.tokenType", example = "Bearer")
        String tokenType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "openapi.login.expiresIn", example = "900")
        long expiresIn) {

    @Override
    public String toString() {
        return "LoginResponse[tokenType=" + tokenType + ", expiresIn=" + expiresIn + "]";
    }
}
