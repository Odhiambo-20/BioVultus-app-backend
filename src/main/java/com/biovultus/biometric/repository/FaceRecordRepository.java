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
    public record MatchScore(String personId, double similarity) {}
}
