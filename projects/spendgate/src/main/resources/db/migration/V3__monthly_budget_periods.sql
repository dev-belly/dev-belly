ALTER TABLE spend_request DROP CONSTRAINT spend_request_department_fkey;

ALTER TABLE department_budget
    DROP CONSTRAINT department_budget_pkey,
    ADD PRIMARY KEY (department, period_start),
    ADD COLUMN opened_by text NOT NULL DEFAULT 'system',
    ADD COLUMN opened_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    ADD COLUMN closed_by text,
    ADD COLUMN closed_at timestamptz,
    ADD COLUMN close_note text,
    ADD CHECK (EXTRACT(DAY FROM period_start) = 1),
    ADD CHECK (
        (closed_at IS NULL AND closed_by IS NULL AND close_note IS NULL)
        OR (closed_at IS NOT NULL AND closed_by IS NOT NULL AND close_note IS NOT NULL
            AND char_length(close_note) BETWEEN 1 AND 280)
    );

UPDATE department_budget SET opened_at = period_start::timestamp AT TIME ZONE 'Asia/Shanghai';

CREATE UNIQUE INDEX one_open_period_per_department
    ON department_budget (department) WHERE closed_at IS NULL;

ALTER TABLE spend_request ADD COLUMN period_start date;
UPDATE spend_request AS request SET period_start = budget.period_start
    FROM department_budget AS budget WHERE request.department = budget.department;

ALTER TABLE spend_request
    ALTER COLUMN period_start SET NOT NULL,
    ADD FOREIGN KEY (department, period_start) REFERENCES department_budget (department, period_start),
    DROP CONSTRAINT spend_request_status_check,
    ADD CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN'));

DROP INDEX spend_request_by_department;
DROP INDEX spend_request_by_requester;
CREATE INDEX spend_request_by_period
    ON spend_request (department, period_start, submitted_at DESC, id DESC);
CREATE INDEX spend_request_by_period_and_requester
    ON spend_request (department, period_start, requester, submitted_at DESC, id DESC);

ALTER TABLE request_event
    DROP CONSTRAINT request_event_kind_check,
    ADD CHECK (kind IN ('SUBMITTED', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    ADD COLUMN approved_cents bigint;

UPDATE request_event AS event SET approved_cents = request.cents
    FROM spend_request AS request WHERE event.request_id = request.id AND event.kind = 'APPROVED';

ALTER TABLE request_event ADD CHECK (CASE WHEN kind = 'APPROVED'
    THEN approved_cents IS NOT NULL AND approved_cents BETWEEN 1 AND 99999999 ELSE approved_cents IS NULL END);

DROP INDEX one_decision;
CREATE UNIQUE INDEX one_final_event ON request_event (request_id) WHERE kind <> 'SUBMITTED';
