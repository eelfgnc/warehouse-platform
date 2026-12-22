-- Mirrors infra/postgres/01-init-databases.sh (ADR-0018 decision 7) for the Testcontainers database warehouse_db:
-- owner role for Flyway, app role for the application with DML only.
CREATE ROLE warehouse_owner LOGIN PASSWORD 'owner';
CREATE ROLE warehouse_app LOGIN PASSWORD 'app';
ALTER DATABASE warehouse_db OWNER TO warehouse_owner;
REVOKE ALL ON DATABASE warehouse_db FROM PUBLIC;
GRANT CONNECT ON DATABASE warehouse_db TO warehouse_app;
ALTER SCHEMA public OWNER TO warehouse_owner;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO warehouse_app;
ALTER DEFAULT PRIVILEGES FOR ROLE warehouse_owner IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO warehouse_app;
ALTER DEFAULT PRIVILEGES FOR ROLE warehouse_owner IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO warehouse_app;
