-- Recipients a route may name, for the channels that address people: ADMIN, OWNER, USER:<id>, DEPT:<departmentId>
-- (the department's manager). Empty keeps the default: the notification's recipient, or the company's admins.

ALTER TABLE notification_route ADD COLUMN recipients TEXT;
