package com.biovultus.biometric.dto;

import java.util.List;
import java.util.Map;

public record FaceMatchResponse(String status, List<FaceCandidateResponse> candidates) {
    public record FaceCandidateResponse(
            String personId,
            double similarity,
            Map<String, Object> personData) {}
}
