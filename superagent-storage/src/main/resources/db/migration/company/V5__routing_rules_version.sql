-- Which routing rules picked a task's model: the rule set plus the tier boundaries it read (a short hash). Without
-- it, a change to defaults or tiers can only be compared by time, not by rule.
ALTER TABLE task_model_choice ADD COLUMN rules_version VARCHAR(64);

-- How the task's model was chosen (judge / fixed / escalation / experiment / ...), kept as a column so cost can be
-- grouped by it in SQL rather than parsed out of the summary JSON.
ALTER TABLE obs_trace ADD COLUMN routing VARCHAR(24);
