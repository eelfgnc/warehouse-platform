-- Mirrors infra/postgres/01-init-databases.sh (ADR-0018 decision 7) for the Testcontainers database inbound_db:
-- owner role for Flyway, app role for the application with DML only.
CREATE ROLE inbound_owner LOGIN PASSWORD 'owner';
CREATE ROLE inbound_app LOGIN PASSWORD 'app';
ALTER DATABASE inbound_db OWNER TO inbound_owner;
REVOKE ALL ON DATABASE inbound_db FROM PUBLIC;
GRANT CONNECT ON DATABASE inbound_db TO inbound_app;
ALTER SCHEMA public OWNER TO inbound_owner;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO inbound_app;
ALTER DEFAULT PRIVILEGES FOR ROLE inbound_owner IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO inbound_app;
ALTER DEFAULT PRIVILEGES FOR ROLE inbound_owner IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO inbound_app;
