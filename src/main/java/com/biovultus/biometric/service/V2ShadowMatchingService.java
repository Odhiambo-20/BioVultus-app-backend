package com.biovultus.biometric.service;

import com.biovultus.biometric.repository.FaceRecordRepository;
import com.biovultus.biometric.repository.FaceRecordRepository.FaceRecordRow;
import com.biovultus.biometric.repository.FaceRecordRepository.V2MatchRow;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class V2ShadowMatchingService {
    private static final Logger log = LoggerFactory.getLogger(V2ShadowMatchingService.class);
    private final FaceRecordRepository repository;
    private final boolean enabled;
    private final double threshold;

    public V2ShadowMatchingService(FaceRecordRepository repository,
            @Value("${biometric.v2.shadow.enabled:false}") boolean enabled,
            @Value("${biometric.similarity-threshold:0.30}") double threshold) {
        this.repository = repository;
        this.enabled = enabled;
        this.threshold = threshold;
    }

    public void compare(double[] normalizedQuery, List<FaceRecordRow> legacyRows) {
        if (!enabled) return;
        try {
            List<V2MatchRow> v2Rows = repository.findNearestV2(normalizedQuery, 50);
            FaceRecordRow legacy = legacyRows.isEmpty() ? null : legacyRows.get(0);
            V2MatchRow v2 = v2Rows.isEmpty() ? null : v2Rows.get(0);
            log.info("[V2Shadow] legacy_person={} legacy_similarity={} legacy_match={} v2_person={} " +
                    "v2_similarity={} v2_match={} v2_candidates={} threshold={}",
                    legacy == null ? "NONE" : legacy.personId(),
                    legacy == null ? null : legacy.similarity(),
                    legacy != null && legacy.similarity() > threshold,
                    v2 == null ? "NONE" : v2.personId(),
                    v2 == null ? null : v2.similarity(),
                    v2 != null && v2.similarity() > threshold, v2Rows.size(), threshold);
        } catch (Exception e) {
            log.warn("[V2Shadow] comparison_failed type={} message={}",
                    e.getClass().getSimpleName(), e.getMessage());
        }
    }
}
