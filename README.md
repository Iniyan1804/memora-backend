# Backend (Spring Boot 4.2 Modular Monolith)

Feature-based modular monolith built with Java 21 LTS, Spring Boot 4.2, Spring Data JPA, Spring Security (JWT), Flyway, MinIO, Redis, and Springdoc OpenAPI.

## Package Structure

```text
src/main/java/com/memoryengine/
├── MemoryEngineApplication.java
├── common/
│   ├── config/
│   ├── exception/
│   ├── security/
│   └── storage/
└── features/
    ├── auth/
    ├── user/
    ├── memory/
    ├── event/
    ├── timeline/
    ├── search/
    ├── story/
    └── assistant/
```
