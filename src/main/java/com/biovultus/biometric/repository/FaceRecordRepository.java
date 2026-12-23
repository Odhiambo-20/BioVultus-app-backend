package com.biovultus.biometric.repository;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class FaceRecordRepository {
    private final JdbcTemplate jdbc;

    public FaceRecordRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<FaceRecordRow> findNearest(double[] normalizedQuery, int limit) {
        String vector = toVectorLiteral(normalizedQuery);
        return jdbc.query(
                "SELECT id AS person_id, embedding_json::text AS embedding, metadata_json::text AS person_data, " +
                        "1 - (embedding_vector <=> ?::vector) AS similarity " +
                        "FROM persons WHERE embedding_vector IS NOT NULL " +
                        "ORDER BY embedding_vector <=> ?::vector LIMIT ?",
                ps -> { ps.setString(1, vector); ps.setString(2, vector); ps.setInt(3, limit); },
                (resultSet, rowNumber) -> new FaceRecordRow(
                        resultSet.getString("person_id"),
                        resultSet.getString("embedding"),
                        resultSet.getString("person_data"),
                        resultSet.getDouble("similarity")));
    }

    public List<V2MatchRow> findNearestV2(double[] normalizedQuery, int limit) {
        String vector = toVectorLiteral(normalizedQuery);
        return jdbc.query(
                "SELECT t.id::text AS template_id, p.id::text AS person_id, p.first_name, p.middle_name, p.last_name, " +
                        "p.status, p.age, p.gender, p.address, " +
                        "1 - (t.embedding_vector <=> ?::vector) AS similarity " +
                        "FROM biovultus_v2.biometric_templates t " +
                        "JOIN biovultus_v2.persons p ON p.id = t.person_id " +
                        "WHERE t.is_active = TRUE AND p.deleted_at IS NULL " +
                        "ORDER BY t.embedding_vector <=> ?::vector LIMIT ?",
                ps -> { ps.setString(1, vector); ps.setString(2, vector); ps.setInt(3, limit); },
                (rs, row) -> new V2MatchRow(rs.getString("template_id"), rs.getString("person_id"), rs.getString("first_name"),
                        rs.getString("middle_name"), rs.getString("last_name"), rs.getString("status"),
                        rs.getString("age"), rs.getString("gender"), rs.getString("address"),
                        rs.getDouble("similarity")));
    }

    public UUID startV2Session() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO biovultus_v2.scan_sessions (id, source, status) VALUES (?, 'API', 'PROCESSING')", id);
        return id;
    }

    public UUID saveScanFace(UUID sessionId, int faceIndex) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO biovultus_v2.scan_faces (id, scan_session_id, face_index) VALUES (?, ?, ?)",
                id, sessionId, faceIndex);
        return id;
    }

    public void saveAudit(UUID requestId, UUID sessionId, String action, String result) {
        jdbc.update("INSERT INTO biovultus_v2.audit_events " +
                "(id, event_id, action, resource_type, resource_id, request_id, result) " +
                "VALUES (?, ?, ?, 'SCAN_SESSION', ?, ?, ?)",
                UUID.randomUUID(), UUID.randomUUID(), action, sessionId, requestId, result);
    }

    public void saveEnrollment(UUID personId, long enrollmentNumber, String source, double qualityScore) {
        jdbc.update("INSERT INTO biovultus_v2.enrollments " +
                "(id, person_id, enrollment_number, enrollment_source, quality_score, workflow_status) " +
                "VALUES (?, ?, ?, ?, ?, 'APPROVED')",
                UUID.randomUUID(), personId, enrollmentNumber, source, qualityScore);
    }

    public void finishV2Session(UUID sessionId, String status) {
        jdbc.update("UPDATE biovultus_v2.scan_sessions SET completed_at=CURRENT_TIMESTAMP, status=? WHERE id=?", status, sessionId);
    }

    public void startV2Match(UUID sessionId, UUID scanFaceId, UUID requestId, double threshold, int limit) {
        jdbc.update("INSERT INTO biovultus_v2.match_requests " +
                "(id, scan_session_id, scan_face_id, algorithm_name, model_version, embedding_dimension, threshold_used, candidate_limit, decision) " +
                "VALUES (?, ?, ?, 'AdaFace', 'adaface_ir101', 512, ?, ?, 'PROCESSING')",
                requestId, sessionId, scanFaceId, threshold, limit);
    }

    public void finishV2Match(UUID requestId, String decision) {
        jdbc.update("UPDATE biovultus_v2.match_requests SET completed_at=CURRENT_TIMESTAMP, decision=? WHERE id=?",
                decision, requestId);
    }

    public void saveV2Candidates(UUID requestId, List<V2CandidateScore> scores, double threshold) {
        jdbc.batchUpdate("INSERT INTO biovultus_v2.match_candidates " +
                "(id, match_request_id, person_id, template_id, similarity, rank, threshold_used, accepted, decision_reason) " +
                "VALUES (?, ?, ?::uuid, ?::uuid, ?, ?, ?, ?, ?)", scores, scores.size(), (ps, score) -> {
                    ps.setObject(1, UUID.randomUUID()); ps.setObject(2, requestId);
                    ps.setString(3, score.personId()); ps.setString(4, score.templateId());
                    ps.setDouble(5, score.similarity()); ps.setInt(6, score.rank());
                    ps.setDouble(7, threshold); ps.setBoolean(8, score.similarity() > threshold);
                    ps.setString(9, score.similarity() > threshold ? "ABOVE_THRESHOLD" : "BELOW_THRESHOLD");
                });
    }

    public void saveMatchScores(UUID matchId, List<MatchScore> scores, String decision) {
        if (scores.isEmpty()) return;
        jdbc.batchUpdate(
                "INSERT INTO face_match_scores " +
                        "(id, match_id, person_id, similarity, decision) VALUES (?, ?, ?, ?, ?)",
                scores,
                scores.size(),
                (ps, score) -> {
                    ps.setObject(1, UUID.randomUUID());
                    ps.setObject(2, matchId);
                    ps.setString(3, score.personId());
                    ps.setDouble(4, score.similarity());
                    ps.setString(5, decision);
                });
    }

    private String toVectorLiteral(double[] values) {
        StringBuilder result = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) result.append(',');
            result.append(values[i]);
        }
        return result.append(']').toString();
    }

    public record FaceRecordRow(String personId, String embeddingJson, String personJson, double similarity) {}
    public record V2MatchRow(String templateId, String personId, String firstName, String middleName, String lastName,
                             String status, String age, String gender, String address, double similarity) {}
    public record V2CandidateScore(String templateId, String personId, double similarity, int rank) {}
    public record MatchScore(String personId, double similarity) {}
}
