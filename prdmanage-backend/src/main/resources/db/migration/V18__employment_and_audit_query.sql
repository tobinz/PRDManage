ALTER TABLE t_user
    ADD COLUMN employment_status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'IN_SERVICE',
    ADD COLUMN hire_date DATE NULL,
    ADD COLUMN departure_date DATE NULL,
    ADD CONSTRAINT ck_user_employment_status CHECK (employment_status IN ('IN_SERVICE', 'LEFT')),
    ADD CONSTRAINT ck_user_employment_departure CHECK (employment_status = 'LEFT' OR departure_date IS NULL),
    ADD CONSTRAINT ck_user_employment_dates CHECK (hire_date IS NULL OR departure_date IS NULL OR hire_date <= departure_date);

ALTER TABLE t_operation_log
    ADD INDEX ix_operation_log_time (create_time, id);
