-- Mirrors infra/postgres/01-init-databases.sh (ADR-0018 decision 7) for the Testcontainers database inventory_db:
-- owner role for Flyway, app role for the application with DML only.
CREATE ROLE inventory_owner LOGIN PASSWORD 'owner';
CREATE ROLE inventory_app LOGIN PASSWORD 'app';
ALTER DATABASE inventory_db OWNER TO inventory_owner;
REVOKE ALL ON DATABASE inventory_db FROM PUBLIC;
GRANT CONNECT ON DATABASE inventory_db TO inventory_app;
ALTER SCHEMA public OWNER TO inventory_owner;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO inventory_app;
ALTER DEFAULT PRIVILEGES FOR ROLE inventory_owner IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO inventory_app;
ALTER DEFAULT PRIVILEGES FOR ROLE inventory_owner IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO inventory_app;
