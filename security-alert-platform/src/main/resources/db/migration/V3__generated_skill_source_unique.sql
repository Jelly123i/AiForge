ALTER TABLE sec_generated_skill
    ADD CONSTRAINT uk_generated_skill_source UNIQUE (source_type, source_id);
