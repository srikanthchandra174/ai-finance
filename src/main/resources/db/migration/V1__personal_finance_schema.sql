-- Personal finance profile. Single owner today, but every table carries user_id
-- so the schema doesn't need rework if a spouse login is ever added.
--
-- Money: NUMERIC(15,2) (up to 9,999 crore with paise). Never FLOAT for money.
-- Rates: NUMERIC(6,3) percent, e.g. 8.500 = 8.5% a year.
-- Derived values (net worth, required SIP, savings rate) are NOT stored.
-- They are always recalculated, so they can never go stale.

CREATE TABLE app_user (
    id              BIGSERIAL PRIMARY KEY,
    username        VARCHAR(100) NOT NULL UNIQUE,
    display_name    VARCHAR(100),
    date_of_birth   DATE,
    dependents      SMALLINT     NOT NULL DEFAULT 0 CHECK (dependents >= 0),
    risk_profile    VARCHAR(20)  CHECK (risk_profile IN ('CONSERVATIVE', 'MODERATE', 'AGGRESSIVE')),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE income (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    name        VARCHAR(100)  NOT NULL,              -- e.g. 'Salary', 'Annual bonus', 'Rent received'
    amount      NUMERIC(15,2) NOT NULL CHECK (amount >= 0),
    frequency   VARCHAR(20)   NOT NULL CHECK (frequency IN ('MONTHLY','QUARTERLY','HALF_YEARLY','YEARLY','ONE_TIME')),
    post_tax    BOOLEAN       NOT NULL DEFAULT TRUE, -- take-home (true) or gross (false)
    notes       VARCHAR(500),
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE expense (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    name        VARCHAR(100)  NOT NULL,
    category    VARCHAR(30)   NOT NULL,
    amount      NUMERIC(15,2) NOT NULL CHECK (amount >= 0),
    frequency   VARCHAR(20)   NOT NULL CHECK (frequency IN ('MONTHLY','QUARTERLY','HALF_YEARLY','YEARLY','ONE_TIME')),
    essential   BOOLEAN       NOT NULL DEFAULT TRUE, -- would you still pay this after a job loss?
    notes       VARCHAR(500),
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);
COMMENT ON TABLE expense IS 'Do not record loan EMIs here; they come from the liability table.';

CREATE TABLE asset (
    id             BIGSERIAL PRIMARY KEY,
    user_id        BIGINT        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    name           VARCHAR(100)  NOT NULL,           -- e.g. 'HDFC savings', 'Parag Parikh Flexi Cap'
    type           VARCHAR(30)   NOT NULL,
    current_value  NUMERIC(15,2) NOT NULL CHECK (current_value >= 0),
    as_of_date     DATE          NOT NULL DEFAULT CURRENT_DATE, -- values go stale; the bot shows this date
    notes          VARCHAR(500),
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE liability (
    id                     BIGSERIAL PRIMARY KEY,
    user_id                BIGINT        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    name                   VARCHAR(100)  NOT NULL,
    type                   VARCHAR(30)   NOT NULL,
    outstanding_principal  NUMERIC(15,2) NOT NULL CHECK (outstanding_principal >= 0),
    annual_interest_rate   NUMERIC(6,3)  NOT NULL CHECK (annual_interest_rate >= 0),
    monthly_emi            NUMERIC(15,2) NOT NULL CHECK (monthly_emi >= 0),
    remaining_months       INTEGER       CHECK (remaining_months >= 0),
    as_of_date             DATE          NOT NULL DEFAULT CURRENT_DATE,
    notes                  VARCHAR(500),
    created_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE insurance_policy (
    id              BIGSERIAL PRIMARY KEY,
    user_id         BIGINT        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    name            VARCHAR(100)  NOT NULL,
    type            VARCHAR(30)   NOT NULL,
    sum_insured     NUMERIC(15,2) NOT NULL CHECK (sum_insured >= 0),
    annual_premium  NUMERIC(15,2) NOT NULL DEFAULT 0 CHECK (annual_premium >= 0),
    renewal_date    DATE,
    employer_provided BOOLEAN     NOT NULL DEFAULT FALSE, -- ends when the job ends
    covers_family   BOOLEAN       NOT NULL DEFAULT FALSE,
    notes           VARCHAR(500),
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE financial_goal (
    id                    BIGSERIAL PRIMARY KEY,
    user_id               BIGINT        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    name                  VARCHAR(100)  NOT NULL,
    type                  VARCHAR(30)   NOT NULL,
    target_amount_today   NUMERIC(15,2) NOT NULL CHECK (target_amount_today > 0), -- in today's rupees
    target_date           DATE          NOT NULL,
    current_amount        NUMERIC(15,2) NOT NULL DEFAULT 0 CHECK (current_amount >= 0),
    priority              SMALLINT      NOT NULL DEFAULT 3 CHECK (priority BETWEEN 1 AND 5), -- 1 = highest
    inflation_rate        NUMERIC(6,3)  NOT NULL DEFAULT 6.000,
    expected_return       NUMERIC(6,3)  NOT NULL DEFAULT 10.000,
    notes                 VARCHAR(500),
    created_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- Every change to the profile, including ones made through chat
-- ("actually it's 12 lakh"), so a misread amount can be traced and reverted.
CREATE TABLE profile_change_log (
    id           BIGSERIAL PRIMARY KEY,
    user_id      BIGINT       NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    entity_type  VARCHAR(30)  NOT NULL,
    entity_name  VARCHAR(100) NOT NULL,
    action       VARCHAR(10)  NOT NULL CHECK (action IN ('CREATE', 'UPDATE', 'DELETE')),
    old_value    VARCHAR(1000),
    new_value    VARCHAR(1000),
    source       VARCHAR(10)  NOT NULL CHECK (source IN ('API', 'CHAT')),
    changed_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Names are unique per user, ignoring case, so "HDFC Savings" and "hdfc savings" are the same item.
CREATE UNIQUE INDEX uq_income_name     ON income           (user_id, lower(name));
CREATE UNIQUE INDEX uq_expense_name    ON expense          (user_id, lower(name));
CREATE UNIQUE INDEX uq_asset_name      ON asset            (user_id, lower(name));
CREATE UNIQUE INDEX uq_liability_name  ON liability        (user_id, lower(name));
CREATE UNIQUE INDEX uq_insurance_name  ON insurance_policy (user_id, lower(name));
CREATE UNIQUE INDEX uq_goal_name       ON financial_goal   (user_id, lower(name));

CREATE INDEX idx_change_log_user_time ON profile_change_log (user_id, changed_at DESC);
