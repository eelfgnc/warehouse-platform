-- Mirrors infra/postgres/01-init-databases.sh (ADR-0018 decision 7) for the Testcontainers database fulfillment_db:
-- owner role for Flyway, app role for the application with DML only.
CREATE ROLE fulfillment_owner LOGIN PASSWORD 'owner';
CREATE ROLE fulfillment_app LOGIN PASSWORD 'app';
ALTER DATABASE fulfillment_db OWNER TO fulfillment_owner;
REVOKE ALL ON DATABASE fulfillment_db FROM PUBLIC;
GRANT CONNECT ON DATABASE fulfillment_db TO fulfillment_app;
ALTER SCHEMA public OWNER TO fulfillment_owner;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO fulfillment_app;
ALTER DEFAULT PRIVILEGES FOR ROLE fulfillment_owner IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO fulfillment_app;
ALTER DEFAULT PRIVILEGES FOR ROLE fulfillment_owner IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO fulfillment_app;
