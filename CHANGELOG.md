# Changelog

## [Unreleased]

- Governed credit floor (migration V9). `PUT /api/ostris/communities/{c}/units/{u}/credit-floor`
  (`OSTRIS_COMMUNITY_MANAGE`) sets the floor of every individual account of the unit and of every
  later activation, and must name the decision that adopted it (`policyReference`, `policyDigest`).
  The policy history is append-only and idempotent per decision digest; `GET .../credit-floor` and
  `GET .../credit-floor/history` read it (`OSTRIS_DISCOVERY_READ`). A policy never moves a balance.
- An incoming amount is always accepted, even by an account below its floor (which can now happen
  after a floor is raised); only a debit that would end below the floor is refused.
- Add an application surface for the governance inputs adjudicated
  transactions already require (migration V8 guards their lifecycle):
  - `POST /api/ostris/communities/{c}/resolution-authorities` registers a new
    version of the community resolution authority (controllers and threshold,
    `OSTRIS_COMMUNITY_MANAGE`). The previous version stops being effective
    from the next committed sequence; `GET .../resolution-authorities/current`
    reads the effective one.
  - `POST /api/ostris/communities/{c}/resolution-bases` records a basis as
    `PENDING`, and `POST .../resolution-bases/{id}/finality` moves it to
    `FINAL` or `OVERTURNED` (new permission `OSTRIS_RESOLUTION_RECORD`).
  - `GET /api/ostris/transactions/{id}/governance-payload` returns the exact
    text an authority controller signs under `OSTRIS:TX:GOVAUTH:V1`.
- None of these authorizes a transaction by itself. The commit gate still
  requires the authority's threshold signatures over the governed payload and
  re-checks authority, basis finality and every signature at the commit
  sequence. A recorded finality is an assertion by an authorized caller, not a
  verifiable proof of the process that produced it.

## [0.5.0] - 2026-11-16

- Require IDAX Core Runtime 0.5.0.
- Add the public application surface: discovery of communities, units,
  accounts and credentials, participant activation, credential (device)
  management and transaction status.
- A controller now carries the user who activated it; adding or revoking a
  credential is allowed only to that owner, independently of the credential
  management permission and of superuser status. Controllers created before
  this release have no recorded owner and cannot be managed through this
  surface (migration V6).
- Optionally require a per-operation approval (a fresh authenticator code for
  exactly that change) to add or revoke a credential:
  `ostris.security.credential-approval.required`, off by default (migration V7).
- Only access tokens are accepted as bearer sessions (through Core 0.5.0).

## [0.4.0] - 2026-09-23

- Require IDAX Core Runtime 0.4.0.
- Preserve the normative protocol, proof delivery and frontend extension
  behavior of 0.3.
- Confirm that generated metadata is bundled at build time and does not require
  a separate runtime metadata-fetch cache.

## [0.3.0] - 2026-09-09

- Require IDAX Core Runtime 0.3.0.
- Add the integrated public frontend extension to the IDAX Shell local stack.
- Support authenticated module routing and local Maven candidate validation.
- Preserve the normative protocol specification and verification vectors.

## [0.2.0] - 2026-09-01

- Register osTRIS permissions through the shared IDAX module-catalog lifecycle.
- Compose the shared permission service explicitly for standalone execution.
- Send service-token requests as JSON and verify the platform exchange through
  HTTP and integration tests.
- Expand PostgreSQL security, permission registration and application
  composition coverage.
- Require the public IDAX Core runtime 0.2.0.

## [0.1.0] - 2026-08-28

- Initial public reference implementation and normative specification snapshot.
- Durable protocol-event proof delivery to IDAX Ledger.
- Linux Docker Compose evaluation deployment.
