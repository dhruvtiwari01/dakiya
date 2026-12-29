# Standing project rules

- Work on one named stage per run, then stop and wait for the next stage request.
- Keep the Spring Boot application under `backend/`, the browser application under `frontend/`, and the independent Java receiver SDK under `sdk/receiver-java/`.
- For schema changes, add a new Flyway migration. Never edit an applied migration.
- Write JUnit 5 and Testcontainers tests for every feature. Do not use Mockito.
- Report exactly `tests written, NOT executed` unless the tests actually ran. Never skip, remove, or weaken a test to get a green build.
- Do not force-push, rewrite history, or change repository settings.
- Review every diff for secrets before committing.

## Stage finishing checklist

1. Push all commits and tags; confirm there are no unpushed changes.
2. Watch GitHub Actions until CI is green on `main`. If it fails, make the smallest root-cause fix and retry at most five times.
3. Create and push the `stage-N-green` tag for the completed stage.
4. Update `README.md`, `docs/architecture/DESIGN.md`, and `docs/development/STAGE_NOTES.md` with only accurate stage information.
5. Give a final report with what was built, the test count, CI run URL, tags, and assumptions.
