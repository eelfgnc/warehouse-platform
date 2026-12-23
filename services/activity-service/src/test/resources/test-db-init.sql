-- Mirrors infra/postgres/01-init-databases.sh (ADR-0018 decision 7) for the Testcontainers database activity_db:
-- owner role for Flyway, app role for the application with DML only.
CREATE ROLE activity_owner LOGIN PASSWORD 'owner';
CREATE ROLE activity_app LOGIN PASSWORD 'app';
ALTER DATABASE activity_db OWNER TO activity_owner;
REVOKE ALL ON DATABASE activity_db FROM PUBLIC;
GRANT CONNECT ON DATABASE activity_db TO activity_app;
ALTER SCHEMA public OWNER TO activity_owner;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO activity_app;
ALTER DEFAULT PRIVILEGES FOR ROLE activity_owner IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO activity_app;
ALTER DEFAULT PRIVILEGES FOR ROLE activity_owner IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO activity_app;
