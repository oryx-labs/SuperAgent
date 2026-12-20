-- Permission follow-ups (docs/superagent-permission.html §十一): a rule may carry a condition (ABAC) — a JSON object
-- of expected context / resource attribute values that must all match for the rule to apply.

ALTER TABLE permission_rule ADD COLUMN condition_json TEXT;
