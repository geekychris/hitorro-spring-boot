# ADR 0002: REST surface for virtual documents, assemblies and lifecycles

- Status: **Proposed**
- Ticket: HITORRO-77 (DMS phase 4)
- Repos: `hitorro-basedms` 4.5.0 (model, see its ADR 0004), `hitorro-spring-boot` (module `hitorro-dms-api`)

## Context

basedms 4.5.0 adds containment (ordered children bound early or late to a version), assemblies (frozen snapshots),
diff/render and lifecycles. The REST API needs to expose them without weakening the access rules of ADR 0001.

## Decision

1. **Thin controllers over basedms services.** Children, structure, assemblies and lifecycle promote/demote are
   endpoints under `/api/v1` that call `ContainmentService`, `StructureResolver`, `AssemblyService` and the lifecycle
   service. Binding rules, cycle checks, ACL hiding and the delete guard live in basedms only, so there is one
   implementation for REST and embedded use.
2. **Hidden nodes have their own DTO shape.** A node below BROWSE is returned with path, order and ids only; the DTO has
   no title fields at all, so serialisation cannot leak a title.
3. **Fixed children only.** Query-backed children (like `Container`) are not exposed (open question on the ticket,
   assumed "fixed only").
4. **Errors map to existing statuses.** Cycle, binding and lifecycle-predicate failures are 409/400 through
   `ApiExceptionHandler`; missing permission stays 403/404 as before.
5. **Render is a POST that returns the rendition.** `POST /assemblies/{id}/render?format=pdf` runs the basedms
   `TransformJob` and stores the result as a rendition of the assembly.

## Alternatives considered

- **Re-implementing resolution in the API layer:** duplicates the precedence rules and risks drifting from basedms.
- **One generic `/structure` endpoint doing snapshots too:** conflates a read with a persistent, auditable write.
- **Exposing query-backed children:** no stable order or version, which breaks assemblies.

## Consequences

This module needs basedms 4.5.0 on the classpath. It must be published to hitorro-maven before this PR builds in CI.
