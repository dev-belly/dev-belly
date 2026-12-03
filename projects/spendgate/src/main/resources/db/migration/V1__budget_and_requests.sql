CREATE TABLE department_budget (
    department text PRIMARY KEY,
    period_start date NOT NULL,
    limit_cents bigint NOT NULL CHECK (limit_cents BETWEEN 1 AND 999999999),
    spent_cents bigint NOT NULL DEFAULT 0 CHECK (spent_cents >= 0),
    CHECK (spent_cents <= limit_cents)
);

CREATE TABLE spend_request (
    id uuid PRIMARY KEY,
    submission_key uuid NOT NULL,
    requester text NOT NULL,
    department text NOT NULL REFERENCES department_budget(department),
    title text NOT NULL CHECK (char_length(title) BETWEEN 1 AND 80),
    note text NOT NULL CHECK (char_length(note) BETWEEN 1 AND 280),
    cents bigint NOT NULL CHECK (cents BETWEEN 1 AND 99999999),
    status text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    submitted_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (requester, submission_key)
);

CREATE INDEX spend_request_by_department ON spend_request (department, submitted_at DESC, id DESC);
CREATE INDEX spend_request_by_requester ON spend_request (requester, submitted_at DESC, id DESC);

CREATE TABLE request_event (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    request_id uuid NOT NULL REFERENCES spend_request(id),
    actor text NOT NULL,
    kind text NOT NULL CHECK (kind IN ('SUBMITTED', 'APPROVED', 'REJECTED')),
    note text NOT NULL,
    at timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE UNIQUE INDEX one_submission ON request_event (request_id) WHERE kind = 'SUBMITTED';
CREATE UNIQUE INDEX one_decision ON request_event (request_id) WHERE kind IN ('APPROVED', 'REJECTED');
