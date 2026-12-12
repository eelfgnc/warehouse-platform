#!/bin/bash
# Creates one database per service with an owner role (Flyway only) and an app role
# (runtime, DML only) as defined in ADR-0018 decision 7, plus the Keycloak database.
# Runs once, on first start of an empty data volume.
set -euo pipefail

psql_admin() { psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres "$@"; }

# Argument 1: service name (database is <service>_db), 2: owner password, 3: app password.
# Names and passwords are passed as psql variables (:"ident" / :'literal'), never spliced into
# SQL text, so special characters in .env values cannot break or inject SQL.
create_service_database() {
  local svc="$1" owner_pw="$2" app_pw="$3"
  local db="${svc}_db" owner="${svc}_owner" app="${svc}_app"
  echo "Creating database $db with roles $owner and $app"
  psql_admin -v db="$db" -v owner="$owner" -v app="$app" -v owner_pw="$owner_pw" -v app_pw="$app_pw" <<'SQL'
CREATE ROLE :"owner" LOGIN PASSWORD :'owner_pw';
CREATE ROLE :"app"   LOGIN PASSWORD :'app_pw';
CREATE DATABASE :"db" OWNER :"owner";
REVOKE ALL ON DATABASE :"db" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"db" TO :"app";
SQL
  # Schema ownership, usage and default privileges for objects the owner creates later.
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$db" \
    -v owner="$owner" -v app="$app" <<'SQL'
ALTER SCHEMA public OWNER TO :"owner";
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO :"app";
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO :"app";
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO :"app";
SQL
}

create_service_database seller      "$SELLER_DB_OWNER_PASSWORD"      "$SELLER_DB_APP_PASSWORD"
create_service_database catalog     "$CATALOG_DB_OWNER_PASSWORD"     "$CATALOG_DB_APP_PASSWORD"
create_service_database inbound     "$INBOUND_DB_OWNER_PASSWORD"     "$INBOUND_DB_APP_PASSWORD"
create_service_database warehouse   "$WAREHOUSE_DB_OWNER_PASSWORD"   "$WAREHOUSE_DB_APP_PASSWORD"
create_service_database inventory   "$INVENTORY_DB_OWNER_PASSWORD"   "$INVENTORY_DB_APP_PASSWORD"
create_service_database fulfillment "$FULFILLMENT_DB_OWNER_PASSWORD" "$FULFILLMENT_DB_APP_PASSWORD"
create_service_database attachment  "$ATTACHMENT_DB_OWNER_PASSWORD"  "$ATTACHMENT_DB_APP_PASSWORD"
create_service_database activity    "$ACTIVITY_DB_OWNER_PASSWORD"    "$ACTIVITY_DB_APP_PASSWORD"

echo "Creating Keycloak database"
psql_admin -v kc_pw="$KEYCLOAK_DB_PASSWORD" <<'SQL'
CREATE ROLE keycloak LOGIN PASSWORD :'kc_pw';
CREATE DATABASE keycloak_db OWNER keycloak;
REVOKE ALL ON DATABASE keycloak_db FROM PUBLIC;
-- No service role may connect to the maintenance database either.
REVOKE CONNECT, TEMPORARY ON DATABASE postgres FROM PUBLIC;
SQL
