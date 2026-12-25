# Repository guidelines

Always use a layered architecture in the backend. Organize each domain or module into `model`, `service`, and `controller` packages.

- **`model`** contains entities, value objects, enums, and domain invariants. Keep it independent of HTTP, Spring MVC, and JDBC.
- **`service`** executes use cases, enforces business rules, and defines transaction boundaries. Delegate data access to repositories or persistence adapters. Workers and other entry points call services.
- **`controller`** receives and validates HTTP requests, identifies the caller, invokes the service, and maps the result to an HTTP response. Keep HTTP DTOs in this layer and translate them to service or domain types.

Keep dependencies directed from `controller → service → model`. Services and models must not import controller types. Apply this structure when adding features or changing existing workflows. Write repository content in English. Maintain the root README in both Portuguese (`README.md`) and English (`README.en.md`).
