-- Reference PostgreSQL role separation script for production deployments:
-- Run once as a PostgreSQL superuser before running Flyway migrations as sutra_migrator.
-- Replace placeholder passwords via your secrets manager or psql variables before executing.

-- CREATE ROLE sutra_migrator LOGIN PASSWORD '<STRONG_MIGRATOR_PASSWORD>';
-- CREATE ROLE sutra_app      LOGIN PASSWORD '<STRONG_APP_PASSWORD>';
-- CREATE ROLE sutra_worker   LOGIN PASSWORD '<STRONG_WORKER_PASSWORD>';

-- GRANT CREATE, USAGE ON SCHEMA public TO sutra_migrator;
-- REVOKE CREATE ON SCHEMA public FROM PUBLIC;
-- REVOKE ALL ON SCHEMA public FROM PUBLIC;

-- ALTER DEFAULT PRIVILEGES FOR ROLE sutra_migrator IN SCHEMA public
--     GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO sutra_app;
-- ALTER DEFAULT PRIVILEGES FOR ROLE sutra_migrator IN SCHEMA public
--     GRANT USAGE, SELECT ON SEQUENCES TO sutra_app;
