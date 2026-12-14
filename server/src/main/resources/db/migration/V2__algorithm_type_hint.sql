-- The optional "Algorithm type" dropdown value (null for Auto-detect). Passed to the LLM as a hint only;
-- it never affects measurement.
ALTER TABLE analysis ADD COLUMN algorithm_type_hint VARCHAR(50);
