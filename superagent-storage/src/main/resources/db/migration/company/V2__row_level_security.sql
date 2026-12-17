-- Row-level security: the database itself refuses another company's rows, even when a query forgets company_id.
-- The application sets app.company_id when it borrows a connection (see TenantDataSource); with no company set,
-- current_setting('app.company_id', true) is NULL and no row passes. Code keeps its company_id conditions (they
-- use the indexes); this is the second line of defence.
--
-- Exceptions, all deliberate:
--   worker, worker_registration_token — platform tables (a shared Worker belongs to no company; the registry is
--                                       cross-company), listed here because they carry a company_id column
--   app_user            — sign-in by phone, and "is this phone taken by another company"
--   invitation          — the invite link's token is opened before its company is known
--   worker_binding_code — a Worker connects with its one-time code before it belongs to a company
-- The three lookups are the known follow-up: move them behind a BYPASSRLS platform role.
DO $$
DECLARE
  t text;
BEGIN
  FOR t IN
    SELECT table_name
      FROM information_schema.columns
     WHERE table_schema = current_schema()
       AND column_name = 'company_id'
       AND table_name NOT IN ('worker', 'worker_registration_token', 'app_user', 'invitation',
                             'worker_binding_code')
  LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    EXECUTE format('DROP POLICY IF EXISTS tenant ON %I', t);
    EXECUTE format('CREATE POLICY tenant ON %I USING (company_id = current_setting(''app.company_id'', true)) '
                   'WITH CHECK (company_id = current_setting(''app.company_id'', true))', t);
  END LOOP;
END $$;
