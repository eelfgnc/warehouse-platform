# ADR 0019: Lombok in the backend services

- **Status:** Accepted
- **Date:** 2026-12-24
- **Decided by:** Product owner
- **Relation to other ADRs:** Adds to ADR-0003 (build) and ADR-0013 (coverage). Contradicts none.

## Context

The services use records for data, but JPA entities, Spring beans and loggers still need hand-written getters, constructors and logger fields. On 2026-12-24 `src/main` of the services held about 110 one-line getters and 30 logger declarations, and most beans had a constructor that only assigns its fields. This code has to be written, read and reviewed without carrying any rule.

## Options

### Option 1: Lombok, limited to an allowlist of annotations
- **Pros:** removes the boilerplate; the version is managed by Spring Boot; compile time only, not in the running application.
- **Cons:** works through compiler internals, so a new Java version may need a newer Lombok first; needs IDE support; generated code is not visible in the source.

### Option 2: Lombok without restrictions
- **Pros:** least code.
- **Cons:** `@Data` and `@Setter` open entities to changes that bypass their business methods, and generated `equals`/`hashCode` do not suit JPA entities.

### Option 3: No Lombok (as before)
- **Pros:** no extra tool, everything visible.
- **Cons:** the boilerplate stays.

## Decision

**Option 1.**

| Annotation | Use |
|---|---|
| `@Getter` | On JPA entities. A getter with its own logic is written by hand; Lombok then skips it. |
| `@NoArgsConstructor(access = PROTECTED)` | The constructor JPA needs. `PRIVATE` for classes with only static members. |
| `@RequiredArgsConstructor` | Beans whose constructor only assigns `final` fields. Write the constructor by hand if it validates, computes or needs an annotation such as `@Value` or `@Qualifier` on a parameter. |
| `@Slf4j` | Loggers. |

- **Not allowed:** `@Data`, `@Value`, `@Setter`, `@EqualsAndHashCode`, `@ToString`, `@SneakyThrows`. `lombok.config` in every project turns them into compile errors. Any other annotation needs a change of this ADR.
- **Records stay the choice** for requests, responses, events and value objects.
- Entities change only through methods with a business meaning, for example `lockTrackingMode(...)`.
- Build: `lombok` as an `optional` dependency without a version, and as `annotationProcessorPaths` of the compiler plugin, because javac no longer runs unnamed annotation processors since JDK 23. Another processor must be added to the same list.
- `lombok.addLombokGeneratedAnnotation = true`: JaCoCo leaves generated code out, so the coverage gate still measures hand-written code only.

## Consequences

- **Positive:** less code to write and review; new services copy the setup from catalog-service.
- **Negative:** before a Java upgrade, check that the managed Lombok version supports it. The order of `final` fields is now the order of the constructor parameters: reordering two fields of the same type silently swaps arguments of callers that use `new`.
- **Migration:** catalog-service first (#232), the other services and the gateway afterwards (#233).
