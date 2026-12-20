-- Permission follow-ups (docs/superagent-permission.html §十一): a company on its own permission system may also
-- keep the built-in deny rules as an extra refusal (mixed mode); off unless the administrator turns it on.

ALTER TABLE permission_provider_config ADD COLUMN local_deny BOOLEAN NOT NULL DEFAULT FALSE;
