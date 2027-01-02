# Project Instructions

Do not add `Co-authored-by:` or other co-author / AI attribution footers to
commit messages unless the user explicitly asks for them. If such a trailer is
injected into a commit you just created (and it is not pushed), rewrite the
commit message to remove it before finishing.

Never modify generated translation files, including any `Translation_*.java`
files and files under
`server-core/src/main/java/io/onedev/server/web/translation/`. Translation
files are generated automatically.

Do not add tests for trivial or minor changes unless the user explicitly asks
for them.

When making changes, do not consider backward compatibility unless the user
explicitly asks for it.

Do not add migration logic for database data or build spec changes unless the
user explicitly asks for it.

Do not add automated tests for data or build spec migrations unless the user
explicitly asks for them.

Do not run Maven after changing files unless the user explicitly asks for it.

Avoid defensive coding. Rely on established contracts and invariants within the
codebase. Skip redundant null checks, guards, and fallback paths for states those
contracts rule out. Validate untrusted input at the boundary, handle expected
failures, and let unexpected failures surface. In migrations, access properties
directly when the source format guarantees their presence.

When adding a field to an existing class, place it with the other fields.
Place any getter or setter for that field with the existing getters and setters.

Prefer field injection over constructor injection wherever possible for
`@Singleton` services and Wicket components/pages.

**Permission checks.** Enforce permissions at application boundaries, such
as server-side GUI components and REST API endpoints, whenever possible.
Avoid permission checks in service methods when callers can fully authorize
the operation.

**Service Permission Contract:** Public service methods that check a user's
permissions must accept the user's `Subject` instead of a `User` for those
checks. A `Subject` parameter signals permission checks; without one, the
method runs without permission checks. Internal methods may accept `User`
and leave authorization to their callers. Document any exception explicitly
on the method.

**Open Session in View:** A single Wicket request cycle is normally handled
within a single Hibernate session. OneDev opens the session at the start of
the request cycle and closes it afterwards.

**Hibernate Session Isolation:** Do not share Hibernate-loaded entity objects
across Hibernate sessions. For example, a project loaded by ID during Wicket
page initialization must not be reused in a link's `onClick` listener, which
runs in another request cycle and Hibernate session. Store the project ID
instead, and load the project again using that ID in the listener's session.

**Hibernate entity caches.** When derived data belongs to one entity and should
be reused within a Hibernate session, cache it lazily in a `transient` field
on that entity. Hibernate reuses the managed instance within the session, and
a new session loads an instance with an empty cache.

**Wicket Serialization Safety:** Wicket pages, behaviors, and components are
serialized to disk after a request is processed. Their serialized state must
not contain any Hibernate entities. Store Hibernate entities either in
`transient` fields or in detachable Wicket models, and detach those models
in the `onDetach()` method of the relevant page, behavior, or component.

Use the bean editor for settings UI whenever possible. Style UI appropriately
to look polished and consistent with other pages. Prefer existing CSS classes
from Bootstrap or `base.css` whenever possible.

Users may continue privileged work in an existing session after their
privileges are revoked. Revoked privileges must be denied in a new session.
Do not report continued access within the existing session as a security bug
or require immediate revocation within that session.

**Wicket rule enforcement.** When a stateful Wicket component uses server-side
visibility or enablement to enforce a rule (such as a permission check), do
not repeat that check in its listeners or in any subsequent stateful
component reachable only through those listeners. This applies to the same
action and resource within the session, including after a `runAs` switch.
Revalidate rules that depend on current business state.

Run `./dev.sh prod` from repository root to start dev server if you want to 
do some tasks with the live instance. Make sure to stop it by running 
`./dev.sh stop` after tasks are finished.

When setting up or accessing the dev server, always use the username `admin`
and password `admin` unless the user explicitly specifies otherwise.

If a feature requires a subscription, sign in as an administrator and request
a trial from the subscription management page.
