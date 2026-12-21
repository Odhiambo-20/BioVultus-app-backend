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
