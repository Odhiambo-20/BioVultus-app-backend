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
