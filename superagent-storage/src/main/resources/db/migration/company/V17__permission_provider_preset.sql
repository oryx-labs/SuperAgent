-- Permission follow-ups (docs/superagent-permission.html §十一): which protocol the company's PDP speaks.
-- STANDARD is the platform's own JSON contract; OPA / OPENFGA / CEDAR are the common engines' native shapes.

ALTER TABLE permission_provider_config ADD COLUMN preset VARCHAR(16) NOT NULL DEFAULT 'STANDARD';
