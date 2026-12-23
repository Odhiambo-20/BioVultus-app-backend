# BioVultus Backend

Java 17 and Spring Boot backend for the BioVultus application.

## Run locally

1. Create a PostgreSQL database named `biovultus`.
2. Set `DATABASE_USERNAME` and `DATABASE_PASSWORD`.
3. Run:

```bash
mvn spring-boot:run
```

Health endpoint:

```text
GET http://localhost:8080/api/health
```

OpenAPI UI:

```text
http://localhost:8080/swagger-ui/index.html
```

The project uses Flyway migrations and validates the JPA schema at startup.

## V2 biometric matching and cosine-similarity audit

The production matcher uses the `biovultus_v2` schema. For every scan, the
submitted face embedding is compared with every active enrolled embedding.
The comparison results are stored in:

```text
biovultus_v2.match_candidates
```

The submitted scan embedding itself is not persisted. Only its comparison
results are stored, which allows verification without retaining temporary scan
embeddings.

For a known person, the matching candidate has:

- `accepted = true`
- `decision_reason = ABOVE_THRESHOLD`
- a similarity at or above `threshold_used`

For an unknown person, the request has `decision = NO_MATCH`. Its candidate
rows still show the similarity against every enrolled person, but all are
normally rejected with `decision_reason = BELOW_THRESHOLD`.

### View all scan comparison scores

Run this on the production server. It displays each request, compared person,
cosine similarity, rank, acceptance decision, and timestamp:

```bash
docker exec -it server-postgres-1 psql \
  -U biovultus_user -d biovultus \
  -c "SELECT
        mr.id AS request_id,
        mr.decision,
        mc.person_id,
        mc.similarity,
        mc.rank,
        mc.accepted,
        mc.decision_reason,
        mr.started_at
      FROM biovultus_v2.match_requests mr
      JOIN biovultus_v2.match_candidates mc
        ON mc.match_request_id = mr.id
      ORDER BY mr.started_at DESC, mc.rank;"
```

### View the latest unknown scan scores

This filters the results to requests where no enrolled person reached the
configured similarity threshold:

```bash
docker exec -it server-postgres-1 psql \
  -U biovultus_user -d biovultus \
  -c "SELECT
        mr.id AS request_id,
        mr.decision,
        mr.threshold_used,
        mc.person_id,
        mc.similarity,
        mc.rank,
        mc.accepted,
        mc.decision_reason
      FROM biovultus_v2.match_requests mr
      JOIN biovultus_v2.match_candidates mc
        ON mc.match_request_id = mr.id
      WHERE mr.decision = 'NO_MATCH'
      ORDER BY mr.started_at DESC, mc.rank;"
```

`similarity` is the cosine-similarity score between the submitted face
embedding and the enrolled person's stored 512-dimensional embedding.

## Search algorithm and query flow

The backend uses **cosine similarity** over 512-dimensional AdaFace
embeddings. PostgreSQL `pgvector` performs the vector search using the cosine
distance operator:

```text
embedding_vector <=> query_vector
```

The application converts that distance to a similarity score:

```text
similarity = 1 - cosine_distance
```

### V2 search process

1. The FE sends one 512-value embedding to the Java API.
2. The backend validates that the embedding has exactly 512 values.
3. The incoming embedding is L2-normalized.
4. PostgreSQL searches active rows in
   `biovultus_v2.biometric_templates`, joined to
   `biovultus_v2.persons`.
5. Deleted persons and inactive templates are excluded.
6. Results are ordered by cosine distance, nearest first, and limited to the
   top 50 candidates.
7. Each candidate's similarity is compared with the configured threshold,
   currently `0.30`.
8. Every candidate score is persisted in
   `biovultus_v2.match_candidates`.
9. Candidates above the threshold are returned to the FE with text metadata
   only. The submitted scan image and embedding are not stored.

The core V2 query is equivalent to:

```sql
SELECT
  t.id AS template_id,
  p.id AS person_id,
  1 - (t.embedding_vector <=> :query_vector::vector) AS similarity
FROM biovultus_v2.biometric_templates t
JOIN biovultus_v2.persons p ON p.id = t.person_id
WHERE t.is_active = TRUE
  AND p.deleted_at IS NULL
ORDER BY t.embedding_vector <=> :query_vector::vector
LIMIT 50;
```

The V2 vector column has an HNSW index using `vector_cosine_ops`, allowing
nearest-neighbor searches without comparing the application code manually
against every embedding. The relevant implementation is
`FaceRecordRepository.findNearestV2()`.

### Match decisions

The comparison uses a strict `similarity > threshold` check:

- At or below `0.30`: `NO_MATCH` when no candidate passes.
- Above `0.30`: candidate is accepted.
- One accepted candidate: `CANDIDATE_FOUND`.
- Multiple accepted candidates: `MULTIPLE_DIFFERENT_PROFILES`.

The request, session, candidates, and audit events are persisted in the V2
tables. Only sanitized person metadata is returned to the FE; biometric
vectors and enrolled images are excluded from the response.

## View latest matching logs and similarity comparisons

### View backend logs by time

Show matching-related logs from the last hour and continue following new
entries:

```bash
docker logs --since 1h -f biovultus-java-api 2>&1 | \
  grep --line-buffered -iE 'FACE_MATCH|V2Shadow|similarity|candidate|NO_MATCH|CANDIDATE_FOUND'
```

For a fixed time window, replace `1h` with values such as `10m`, `30m`, or
`24h`:

```bash
docker logs --since 10m biovultus-java-api 2>&1 | \
  grep -iE 'FACE_MATCH|similarity|candidate|NO_MATCH|CANDIDATE_FOUND'
```

### View the latest request and every comparison score

This shows the latest request, its decision, threshold, and every enrolled
template compared with the submitted embedding:

```bash
docker exec -it server-postgres-1 psql \
  -U biovultus_user -d biovultus \
  -c "SELECT
        mr.started_at,
        mr.id AS request_id,
        mr.decision,
        mr.threshold_used,
        mc.person_id,
        p.first_name,
        p.last_name,
        mc.similarity,
        mc.rank,
        mc.accepted,
        mc.decision_reason
      FROM biovultus_v2.match_requests mr
      JOIN biovultus_v2.match_candidates mc
        ON mc.match_request_id = mr.id
      LEFT JOIN biovultus_v2.persons p
        ON p.id = mc.person_id
      WHERE mr.id = (
        SELECT id
        FROM biovultus_v2.match_requests
        ORDER BY started_at DESC
        LIMIT 1
      )
      ORDER BY mc.rank;"
```

### View the latest successful match

```bash
docker exec -it server-postgres-1 psql \
  -U biovultus_user -d biovultus \
  -c "SELECT
        mr.started_at,
        mr.id AS request_id,
        mr.threshold_used,
        mc.person_id,
        p.first_name,
        p.last_name,
        mc.similarity,
        mc.rank,
        mc.accepted,
        mc.decision_reason
      FROM biovultus_v2.match_requests mr
      JOIN biovultus_v2.match_candidates mc
        ON mc.match_request_id = mr.id
      LEFT JOIN biovultus_v2.persons p
        ON p.id = mc.person_id
      WHERE mr.decision = 'CANDIDATE_FOUND'
        AND mr.id = (
          SELECT id
          FROM biovultus_v2.match_requests
          WHERE decision = 'CANDIDATE_FOUND'
          ORDER BY started_at DESC
          LIMIT 1
        )
      ORDER BY mc.rank;"
```

### View the latest unknown/no-match comparison

This displays the unknown scan's similarity against every existing enrolled
person. All rows should normally be rejected because they are at or below the
configured threshold:

```bash
docker exec -it server-postgres-1 psql \
  -U biovultus_user -d biovultus \
  -c "SELECT
        mr.started_at,
        mr.id AS request_id,
        mr.threshold_used,
        mc.person_id,
        p.first_name,
        p.last_name,
        mc.similarity,
        mc.rank,
        mc.accepted,
        mc.decision_reason
      FROM biovultus_v2.match_requests mr
      JOIN biovultus_v2.match_candidates mc
        ON mc.match_request_id = mr.id
      LEFT JOIN biovultus_v2.persons p
        ON p.id = mc.person_id
      WHERE mr.decision = 'NO_MATCH'
        AND mr.id = (
          SELECT id
          FROM biovultus_v2.match_requests
          WHERE decision = 'NO_MATCH'
          ORDER BY started_at DESC
          LIMIT 1
        )
      ORDER BY mc.rank;"
```

## Inspect all V2 tables

The following server-side loop lists every table in `biovultus_v2` and prints
all rows from each table. It is useful for pilot validation and troubleshooting:

```bash
for table in $(docker exec server-postgres-1 psql \
  -U biovultus_user -d biovultus -At \
  -c "SELECT tablename
      FROM pg_tables
      WHERE schemaname = 'biovultus_v2'
      ORDER BY tablename;"); do

  echo
  echo "========== biovultus_v2.$table =========="

  docker exec -i server-postgres-1 psql \
    -U biovultus_user -d biovultus \
    -P pager=off \
    -c "SELECT * FROM biovultus_v2.\"$table\";"
done
```

Run it from the server shell, where Docker and `server-postgres-1` are
available. This command can print personally identifiable information and full
biometric vectors from `biometric_templates`; use it only for controlled
administrative diagnostics and avoid sharing its output.
