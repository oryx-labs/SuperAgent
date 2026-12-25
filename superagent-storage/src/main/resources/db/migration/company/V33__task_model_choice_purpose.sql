-- What a task's chosen model is for: the task itself, its spec, a check, a fix round or its review.
ALTER TABLE task_model_choice ADD COLUMN IF NOT EXISTS purpose VARCHAR(16);
