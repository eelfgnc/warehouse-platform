-- Mirrors infra/postgres/01-init-databases.sh (ADR-0018 decision 7) for the Testcontainers database catalog_db:
-- owner role for Flyway, app role for the application with DML only.
CREATE ROLE catalog_owner LOGIN PASSWORD 'owner';
CREATE ROLE catalog_app LOGIN PASSWORD 'app';
ALTER DATABASE catalog_db OWNER TO catalog_owner;
REVOKE ALL ON DATABASE catalog_db FROM PUBLIC;
GRANT CONNECT ON DATABASE catalog_db TO catalog_app;
ALTER SCHEMA public OWNER TO catalog_owner;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO catalog_app;
ALTER DEFAULT PRIVILEGES FOR ROLE catalog_owner IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO catalog_app;
ALTER DEFAULT PRIVILEGES FOR ROLE catalog_owner IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO catalog_app;
