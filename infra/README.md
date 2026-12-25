# Local infrastructure (ADR-0014)

Docker Compose environment for local development. Everything here is **dev-only**: sample
passwords and secrets must never be used anywhere else.

## Start and stop

Run from the repository root:

```
cp infra/.env.example infra/.env              # once; .env is gitignored
docker compose -f infra/docker-compose.yml up -d --wait
docker compose -f infra/docker-compose.yml --profile tools up -d   # adds Kafka UI
docker compose -f infra/docker-compose.yml --profile "*" down      # stop everything, keep data
docker compose -f infra/docker-compose.yml --profile "*" down -v   # stop everything and wipe all data
```

Always pass `--profile "*"` to `down`: without it Compose ignores containers of profiles that are not enabled
(gateway, services, Kafka UI), leaves them running and still exits with 0.

Kafka accepts messages of up to **10 MB** (`KAFKA_MESSAGE_MAX_BYTES`, see `architecture/services/events.md`). It is the broker default, so it also applies to topics and dead-letter topics that exist already, but only after the
broker was recreated: in an existing setup run `docker compose -f infra/docker-compose.yml up -d` once (the data is kept) and rebuild or restart the services (`up -d --build` with their profiles), so that their producers have the new limit too.
Do both: a service with the new limit against an old broker cannot send a large event.

Kafka data lives in the `kafka-data` volume (`KAFKA_LOG_DIRS`, fixed `CLUSTER_ID`) and survives `down`/`up`.
Init scripts (PostgreSQL databases/roles) and the Keycloak realm import run **only on first
start of an empty volume**. After changing them, run `--profile "*" down -v` and start again.
Profile `apps` starts the gateway and every service that has a compose profile so far. The remaining service profiles and
`observability` are added by the issues that create those components; services can also run outside Docker against the ports below.
Profile `gateway` (also `apps`): `docker compose -f infra/docker-compose.yml --profile gateway up -d --build`
builds `gateway/` and serves it on `GATEWAY_HOST_PORT` (8080, limit 384 MB). Its `*_SERVICE_URL` variables default to
`http://host.docker.internal:808x`, i.e. services started from the IDE; override them in `.env` for containerized services.
Profile `seller` (also `apps`): `docker compose -f infra/docker-compose.yml --profile seller up -d --build --wait` builds `services/seller-service` and serves it on `SELLER_HOST_PORT` (8081, limit 384 MB). It works like the `catalog` profile below; if you change `SELLER_HOST_PORT`, set `SELLER_SERVICE_URL=http://seller:8081` in `.env`. See `services/seller-service/README.md`.
Profile `catalog` (also `apps`): `docker compose -f infra/docker-compose.yml --profile catalog up -d --build --wait` builds `services/catalog-service` and serves it on `CATALOG_HOST_PORT` (8082, limit 384 MB). The gateway reaches it through the default `CATALOG_SERVICE_URL` (`host.docker.internal:8082`, the published port); if you change `CATALOG_HOST_PORT`, set `CATALOG_SERVICE_URL=http://catalog:8082` in `.env`. Tokens are validated against issuer `http://localhost:8180/realms/warehouse` with keys fetched from `keycloak:8180`; see `services/catalog-service/README.md`.
Profile `inbound` (also `apps`): `docker compose -f infra/docker-compose.yml --profile inbound up -d --build --wait` builds `services/inbound-service` and serves it on `INBOUND_HOST_PORT` (8083, limit 384 MB). It works like the `catalog` profile above; if you change `INBOUND_HOST_PORT`, set `INBOUND_SERVICE_URL=http://inbound:8083` in `.env`. See `services/inbound-service/README.md`.
Profile `warehouse` (also `apps`): `docker compose -f infra/docker-compose.yml --profile warehouse up -d --build --wait` builds `services/warehouse-service` and serves it on `WAREHOUSE_HOST_PORT` (8084, limit 384 MB). It works like the `catalog` profile above; if you change `WAREHOUSE_HOST_PORT`, set `WAREHOUSE_SERVICE_URL=http://warehouse:8084` in `.env`. See `services/warehouse-service/README.md`.
Profile `fulfillment` (also `apps`): `docker compose -f infra/docker-compose.yml --profile fulfillment up -d --build --wait` builds `services/fulfillment-service` and serves it on `FULFILLMENT_HOST_PORT` (8086, limit 384 MB). It works like the `catalog` profile above; if you change `FULFILLMENT_HOST_PORT`, set `FULFILLMENT_SERVICE_URL=http://fulfillment:8086` in `.env`. See `services/fulfillment-service/README.md`.
Profile `activity` (also `apps`): `docker compose -f infra/docker-compose.yml --profile activity up -d --build --wait` builds `services/activity-service` and serves it on `ACTIVITY_HOST_PORT` (8088, limit 384 MB). It works like the `catalog` profile above; if you change `ACTIVITY_HOST_PORT`, set `ACTIVITY_SERVICE_URL=http://activity:8088` in `.env`. See `services/activity-service/README.md`.
Profile `inventory` (also `apps`): `docker compose -f infra/docker-compose.yml --profile inventory up -d --build --wait` builds `services/inventory-service` and serves it on `INVENTORY_HOST_PORT` (8085, limit 384 MB). It works like the `catalog` profile above; if you change `INVENTORY_HOST_PORT`, set `INVENTORY_SERVICE_URL=http://inventory:8085` in `.env`. See `services/inventory-service/README.md`.
Profile `attachment` (also `apps`): `docker compose -f infra/docker-compose.yml --profile attachment up -d --build --wait` builds `services/attachment-service` and serves it on `ATTACHMENT_HOST_PORT` (8087, limit 384 MB). It works like the `catalog` profile above; if you change `ATTACHMENT_HOST_PORT`, set `ATTACHMENT_SERVICE_URL=http://attachment:8087` in `.env`. See `services/attachment-service/README.md`.

## Containers, ports and memory (`mem_limit`, ADR-0014)

| Container | Image | Host port | Limit |
|---|---|---|---|
| postgres | `postgres:18.1` | 5432 | 256 MB |
| kafka (KRaft) | `apache/kafka:4.1.0` | 9094 (host listener; `kafka:9092` inside Docker) | 768 MB (heap 512 MB) |
| keycloak | `quay.io/keycloak/keycloak:26.4.0` | 8180 | 768 MB |
| minio | pinned `bitnamilegacy/minio` (ADR-0011) | 9000 (S3), 9001 (console) | 256 MB |
| kafka-ui (`tools`) | `kafbat/kafka-ui:v1.4.2` | 8089 | 300 MB |
| gateway (`gateway`, `apps`) | built from `gateway` | 8080 | 384 MB |
| seller (`seller`, `apps`) | built from `services/seller-service` | 8081 | 384 MB |
| catalog (`catalog`, `apps`) | built from `services/catalog-service` | 8082 | 384 MB |
| inbound (`inbound`, `apps`) | built from `services/inbound-service` | 8083 | 384 MB |
| warehouse (`warehouse`, `apps`) | built from `services/warehouse-service` | 8084 | 384 MB |
| inventory (`inventory`, `apps`) | built from `services/inventory-service` | 8085 | 384 MB |
| activity (`activity`, `apps`) | built from `services/activity-service` | 8088 | 384 MB |
| fulfillment (`fulfillment`, `apps`) | built from `services/fulfillment-service` | 8086 | 384 MB |
| attachment (`attachment`, `apps`) | built from `services/attachment-service` | 8087 | 384 MB |

Host ports can be changed in `.env` (`*_HOST_PORT`; defaults as shown). Containers use `restart: "no"`, so nothing starts again with Docker Desktop.
Infrastructure budget: about 2 GB limits. Ports 8080 (gateway) and 8081-8088 (services) are reserved for the applications, in or outside Docker.

## PostgreSQL (ADR-0007, ADR-0018)

One database per service named `<service>_db` (`seller`, `catalog`, `inbound`, `warehouse`,
`inventory`, `fulfillment`, `attachment`, `activity`) with two login roles each:
`<service>_owner` (Flyway only; owns the database and schema) and `<service>_app` (runtime,
DML via default privileges, no DDL). Plus `keycloak_db` / role `keycloak`. Passwords come from `.env`. PUBLIC has no `CONNECT` on any of these databases or on `postgres`, so a role can connect only to its own database.
Example: `jdbc:postgresql://localhost:5432/inventory_db`.

## Keycloak (ADR-0008, ADR-0017)

Admin console: http://localhost:8180 (`KEYCLOAK_ADMIN` / `KEYCLOAK_ADMIN_PASSWORD` from `.env`).
Realm `warehouse` is imported from `keycloak/warehouse-realm.json` (issuer
`http://localhost:8180/realms/warehouse`).

- Realm roles: `SELLER`, `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`, `ADMIN`, `SERVICE`. Access tokens (5 min)
  carry a flat `roles` claim, `seller_id` and `warehouse_ids`; the attributes are admin-only in the user profile.
- Clients: `warehouse-spa` (public, Authorization Code + PKCE, `http://localhost:5173`); `gateway` (token audience);
  one client-credentials client per backend service (`<service>-service`, service account has realm role `SERVICE` only);
  `seller-provisioning` and `warehouse-provisioning` (Admin API, ADR-0017 B1); `dev-cli` (**dev only**, password grant for curl).
  Client secrets come from `.env`.
- Sample users (**dev-only passwords**): `seller@example.test` / `seller-dev-only` (role `SELLER`, `seller_id` `00000000-0000-7000-8000-000000000001`),
  `admin@example.test` / `admin-dev-only` (role `ADMIN`), `manager@example.test` / `manager-dev-only` (`WAREHOUSE_MANAGER`)
  and `worker@example.test` / `worker-dev-only` (`WAREHOUSE_WORKER`).
- **Fixed sample user IDs** (dev-only; the token `sub`, so dev seeds can link their records to the users) and staff record IDs:

  | User | Keycloak user ID (`sub`) | `staff_record_id` | Used by |
  |---|---|---|---|
  | `seller@example.test` | `00000000-0000-7000-8000-000000000201` | none | seller-service dev seed (sample seller profile) |
  | `admin@example.test` | `00000000-0000-7000-8000-000000000202` | none | none |
  | `manager@example.test` | `00000000-0000-7000-8000-000000000203` | `00000000-0000-7000-8000-000000000301` | warehouse-service dev seed (#66, staff membership) |
  | `worker@example.test` | `00000000-0000-7000-8000-000000000204` | `00000000-0000-7000-8000-000000000302` | warehouse-service dev seed (#66, staff membership) |

  `staff_record_id` is the ADR-0017 B.3 marker: admin-only in the user profile, not in tokens and not user-editable;
  the warehouse dev seed must create its staff records with exactly these IDs.
- **Default dev warehouse ID** `00000000-0000-7000-8000-000000000101`: the manager and the worker carry it as
  `warehouse_ids`. warehouse-service's dev seed must create its default warehouse with exactly this ID.
- The `roles` claim of users created later through the Admin API also contains Keycloak's default roles
  (`default-roles-warehouse`, `offline_access`, `uma_authorization`); services must ignore unknown roles.
- The issuer is fixed to `http://localhost:8180/realms/warehouse` (`KC_HOSTNAME`), also for containers that
  reach Keycloak as `keycloak:8180`.
- **Self-registration** for seller applicants (UC-SELLER-001): choose "Register" on the login page of the web application.
  The applicant chooses a username and can sign in with it or with the e-mail address; the address is not verified
  (no mail server in v1). A new user has only Keycloak's default roles; `seller_id`, `warehouse_ids` and `staff_record_id`
  cannot be set in the form. With the stack running, `python infra/keycloak/check-registration.py` registers a test user
  and checks all of this.
  `registrationEmailAsUsername` must stay `false`: Keycloak would also apply it to users created through the Admin API and
  replace the usernames of staff members (UC-WAREHOUSE-010) by their e-mail addresses. An existing local realm keeps its old
  setting until the volumes are recreated or "Email as username" is switched off in the admin console (Realm settings, Login).
- **Fine-Grained Admin Permissions (FGAP v2)** are on for the whole realm (`adminPermissionsEnabled`). The permissions
  live in the `authorizationSettings` of the client `admin-permissions` in the realm export.
- **Provisioning clients (ADR-0017 B1):** neither `seller-provisioning` nor `warehouse-provisioning` has a
  `realm-management` role. One shared permission grants both `view`, `manage` and `map-roles` on all users. It has to be
  one: every permission on a resource must grant, so a second permission on all users would refuse both clients. Which
  realm roles a client can map is decided by a permission of its own:

  | Client | `map-role` on | Integration test against the export |
  |---|---|---|
  | `seller-provisioning` | `SELLER` | seller-service |
  | `warehouse-provisioning` | `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` | warehouse-service |

  Neither can map any other role (so not `ADMIN`) to a user or change realm, client, role or group configuration. The
  permissions refer to the three roles by their fixed IDs, so keep the `id` of these roles in the export. The clients
  cannot read the realm's roles; the services take the role representation from the roles that can be mapped to the user.
- **Never give a group a privileged role.** Keycloak 26.4 does not check the groups of a user that is *created* by a
  caller who may manage all users (`POST /users` with `groups`), and no permission can close that. Either provisioning
  client can therefore create an account inside any existing group and the account gets that group's roles. The export
  defines no group and the clients cannot create one or map a role to one, so this gives nothing today. But a group with
  `ADMIN` added in the console would give `ADMIN` to whoever holds one of the two secrets.
- **Remaining risk: the secret of either provisioning client still gives `ADMIN` access.** `manage` covers all users,
  so whoever holds a secret can reset the password of an Admin and sign in as that Admin. They can also create, change
  and delete accounts (including an Admin's). With the secret of `seller-provisioning` they can create an account with
  `SELLER` and any `seller_id`, which opens that seller's data; with the secret of `warehouse-provisioning` an account
  with a staff role and any `warehouse_ids`. The services themselves only touch the users they have linked, which does
  not help against a leaked secret. Whether Admin accounts get extra protection in Keycloak is open (#229).
- Keycloak cannot restrict a client to single attributes; seller-service writes only `seller_id`, warehouse-service only
  `warehouse_ids`, `staff_record_id` and the profile data of its staff members.
- An existing local realm keeps its old permissions until the volumes are recreated.

```
curl -s -X POST http://localhost:8180/realms/warehouse/protocol/openid-connect/token \
  -d grant_type=password -d client_id=dev-cli \
  -d username=seller@example.test -d password=seller-dev-only
```

## MinIO

S3 endpoint `http://localhost:9000` (path-style), console http://localhost:9001, bucket `warehouse-attachments`
created at start. Credentials in `.env`.
