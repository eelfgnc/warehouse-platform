-- Mirrors the infra init script (ADR-0018 decision 7): owner role for Flyway, app role for the application.
CREATE ROLE catalog_owner LOGIN PASSWORD 'owner';
CREATE ROLE catalog_app LOGIN PASSWORD 'app';
ALTER SCHEMA public OWNER TO catalog_owner;
