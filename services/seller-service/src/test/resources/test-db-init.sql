-- Mirrors infra/postgres/01-init-databases.sh (ADR-0018 decision 7) for the Testcontainers database seller_db:
-- owner role for Flyway, app role for the application with DML only.
CREATE ROLE seller_owner LOGIN PASSWORD 'owner';
CREATE ROLE seller_app LOGIN PASSWORD 'app';
ALTER DATABASE seller_db OWNER TO seller_owner;
REVOKE ALL ON DATABASE seller_db FROM PUBLIC;
GRANT CONNECT ON DATABASE seller_db TO seller_app;
ALTER SCHEMA public OWNER TO seller_owner;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO seller_app;
ALTER DEFAULT PRIVILEGES FOR ROLE seller_owner IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO seller_app;
ALTER DEFAULT PRIVILEGES FOR ROLE seller_owner IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO seller_app;
