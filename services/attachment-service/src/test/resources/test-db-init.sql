-- Mirrors infra/postgres/01-init-databases.sh (ADR-0018 decision 7) for the Testcontainers database attachment_db:
-- owner role for Flyway, app role for the application with DML only.
CREATE ROLE attachment_owner LOGIN PASSWORD 'owner';
CREATE ROLE attachment_app LOGIN PASSWORD 'app';
ALTER DATABASE attachment_db OWNER TO attachment_owner;
REVOKE ALL ON DATABASE attachment_db FROM PUBLIC;
GRANT CONNECT ON DATABASE attachment_db TO attachment_app;
ALTER SCHEMA public OWNER TO attachment_owner;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO attachment_app;
ALTER DEFAULT PRIVILEGES FOR ROLE attachment_owner IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO attachment_app;
ALTER DEFAULT PRIVILEGES FOR ROLE attachment_owner IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO attachment_app;
