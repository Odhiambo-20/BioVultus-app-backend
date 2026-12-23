package com.biovultus.biometric.service;

import com.biovultus.biometric.dto.FaceMatchResponse;
import com.biovultus.biometric.dto.FaceMatchResponse.FaceCandidateResponse;
import com.biovultus.biometric.repository.FaceRecordRepository;
import com.biovultus.biometric.repository.FaceRecordRepository.FaceRecordRow;
import com.biovultus.biometric.repository.FaceRecordRepository.MatchScore;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class FaceMatchingService {
    private static final int DIMENSION = 512;
    private static final double SIMILARITY_THRESHOLD = 0.30;
    private static final TypeReference<Map<String, Object>> PROFILE_TYPE = new TypeReference<>() {};

    private static final List<String> EXCLUDED_FIELDS = List.of(
            "embedding", "vector", "biometric", "photo", "photo_path",
            "photo_url", "image", "image_path", "image_url");

    private final FaceRecordRepository repository;
    private final ObjectMapper objectMapper;
    private final V2ShadowMatchingService v2Shadow;
    private final boolean v2PrimaryEnabled;
    private final boolean v2ShadowEnabled;

    public FaceMatchingService(FaceRecordRepository repository, ObjectMapper objectMapper,
                               V2ShadowMatchingService v2Shadow,
                               @Value("${biometric.v2.primary.enabled:false}") boolean v2PrimaryEnabled,
                               @Value("${biometric.v2.shadow.enabled:false}") boolean v2ShadowEnabled) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.v2Shadow = v2Shadow;
        this.v2PrimaryEnabled = v2PrimaryEnabled;
        this.v2ShadowEnabled = v2ShadowEnabled;
    }

    public FaceMatchResponse search(float[] incomingEmbedding) {
        validateEmbedding(incomingEmbedding);
        final double[] query = normalize(incomingEmbedding);
        final List<ScoredCandidate> candidates = new ArrayList<>();
        // Legacy public.* tables may be absent after V2 cutover. Query them only
        // while explicitly running legacy fallback or shadow comparison.
        final List<FaceRecordRow> nearestRows = (!v2PrimaryEnabled || v2ShadowEnabled)
                ? repository.findNearest(query, 50) : List.of();
        final List<com.biovultus.biometric.repository.FaceRecordRepository.V2MatchRow> v2Rows =
                repository.findNearestV2(query, 50);
        if (v2ShadowEnabled) {
            v2Shadow.compare(query, nearestRows);
        }
        final UUID v2SessionId = repository.startV2Session();
        final UUID v2RequestId = UUID.randomUUID();
        final UUID scanFaceId = repository.saveScanFace(v2SessionId, 0);
        repository.startV2Match(v2SessionId, scanFaceId, v2RequestId, SIMILARITY_THRESHOLD, 50);
        // Link the request to the detected face without persisting the submitted image or embedding.
        repository.saveAudit(v2RequestId, v2SessionId, "FACE_MATCH_REQUEST", "PROCESSING");
        repository.saveV2Candidates(v2RequestId, v2Rows.stream().map((row) ->
                new FaceRecordRepository.V2CandidateScore(row.templateId(), row.personId(), row.similarity(), v2Rows.indexOf(row) + 1)).toList(), SIMILARITY_THRESHOLD);

        if (v2PrimaryEnabled) {
            for (var row : v2Rows) {
                if (row.similarity() > SIMILARITY_THRESHOLD) {
                    Map<String, Object> person = new LinkedHashMap<>();
                    person.put("firstName", row.firstName()); person.put("middleName", row.middleName());
                    person.put("lastName", row.lastName()); person.put("status", row.status());
                    person.put("age", row.age()); person.put("gender", row.gender()); person.put("address", row.address());
                    candidates.add(new ScoredCandidate(row.personId(), row.similarity(), sanitize(person)));
                }
            }
            String decision = candidates.isEmpty() ? "NO_MATCH" : candidates.size() == 1 ? "CANDIDATE_FOUND" : "MULTIPLE_DIFFERENT_PROFILES";
            repository.finishV2Match(v2RequestId, decision);
            repository.finishV2Session(v2SessionId, decision);
            repository.saveAudit(v2RequestId, v2SessionId, "FACE_MATCH_COMPLETED", decision);
            return response(decision, candidates);
        }
        repository.finishV2Match(v2RequestId, "SHADOW_ONLY");
        repository.finishV2Session(v2SessionId, "SHADOW_ONLY");
        repository.saveAudit(v2RequestId, v2SessionId, "FACE_MATCH_COMPLETED", "SHADOW_ONLY");

        for (FaceRecordRow row : nearestRows) {
            try {
                double similarity = row.similarity();
                if (similarity > SIMILARITY_THRESHOLD) {
                    Map<String, Object> person = objectMapper.readValue(row.personJson(), PROFILE_TYPE);
                    candidates.add(new ScoredCandidate(row.personId(), similarity, sanitize(person)));
                }
            } catch (Exception ignored) {
                // Skip malformed database records; one bad record must not stop all searches.
            }
        }

        final UUID matchId = UUID.randomUUID();
        if (candidates.isEmpty()) {
            repository.saveMatchScores(matchId,
                    nearestRows.stream()
                            .map(row -> new MatchScore(row.personId(), row.similarity()))
                            .toList(),
                    "NO_MATCH");
            return response("NO_MATCH", List.of());
        }
        if (candidates.size() == 1) {
            repository.saveMatchScores(matchId,
                    candidates.stream().map(c -> new MatchScore(c.personId(), c.similarity())).toList(),
                    "CANDIDATE_FOUND");
            return response("CANDIDATE_FOUND", candidates);
        }

        boolean identical = candidates.stream()
                .map(candidate -> normalizeValue(candidate.personData()))
                .distinct()
                .count() == 1;
        final String status = identical ? "DUPLICATE_RECORDS" : "MULTIPLE_DIFFERENT_PROFILES";
        final List<ScoredCandidate> returned = identical ? List.of(candidates.get(0)) : candidates;
        repository.saveMatchScores(matchId,
                candidates.stream().map(c -> new MatchScore(c.personId(), c.similarity())).toList(),
                status);
        return response(status, returned);
    }

    private FaceMatchResponse response(String status, List<ScoredCandidate> candidates) {
        return new FaceMatchResponse(status, candidates.stream()
                .map(candidate -> new FaceCandidateResponse(
                        candidate.personId(),
                        Math.round(candidate.similarity() * 1_000_000d) / 1_000_000d,
                        candidate.personData()))
                .toList());
    }

    private Map<String, Object> sanitize(Map<String, Object> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach((key, value) -> {
            if (!EXCLUDED_FIELDS.contains(key.toLowerCase())) {
                result.put(key, value instanceof Map<?, ?> map
                        ? sanitize((Map<String, Object>) map)
                        : value instanceof List<?> list ? list.stream().map(this::sanitizeValue).toList() : value);
            }
        });
        return result;
    }

    private Object sanitizeValue(Object value) {
        return value instanceof Map<?, ?> map ? sanitize((Map<String, Object>) map) : value;
    }

    private Object normalizeValue(Object value) {
        if (value instanceof String text) return text.replaceAll("\\s+", "").toLowerCase();
        if (value instanceof Map<?, ?> map) {
            return map.entrySet().stream()
                    .map(entry -> Map.entry(String.valueOf(entry.getKey()), normalizeValue(entry.getValue())))
                    .sorted(Map.Entry.comparingByKey())
                    .map(entry -> entry.getKey() + "=" + entry.getValue()).toList();
        }
        if (value instanceof List<?> list) return list.stream().map(this::normalizeValue).toList();
        return value;
    }

    private void validateEmbedding(float[] embedding) {
        if (embedding == null || embedding.length != DIMENSION) {
            throw new IllegalArgumentException("Embedding must contain exactly 512 values");
        }
        double norm = 0;
        for (float value : embedding) {
            if (!Float.isFinite(value)) throw new IllegalArgumentException("Invalid embedding values");
            norm += value * value;
        }
        if (norm == 0) throw new IllegalArgumentException("Embedding norm cannot be zero");
    }

    private double[] normalize(float[] vector) {
        double norm = 0;
        for (float value : vector) norm += value * value;
        norm = Math.sqrt(norm);
        double[] normalized = new double[vector.length];
        for (int i = 0; i < vector.length; i++) normalized[i] = vector[i] / norm;
        return normalized;
    }

    private double dot(double[] left, double[] right) {
        double result = 0;
        for (int i = 0; i < left.length; i++) result += left[i] * right[i];
        return result;
    }

    private record ScoredCandidate(String personId, double similarity, Map<String, Object> personData) {}
}
