create table admin_users (
  id bigserial primary key,
  email text not null unique,
  password_hash text not null,
  role text not null default 'HR',
  created_at timestamptz not null default now()
);

create table candidates (
  id bigserial primary key,
  name text not null,
  phone text not null,
  email text not null unique,
  branch text not null,
  details text,
  photo_file text,
  status text not null check (status in ('UNVERIFIED','PENDING','ACCEPTED','REJECTED')),
  email_verified_at timestamptz,
  phone_verified_at timestamptz,
  registration_token_hash text not null unique,
  created_at timestamptz not null default now()
);

create table consents (
  id bigserial primary key,
  candidate_id bigint not null references candidates on delete cascade,
  notice_version text not null,
  agreed_at timestamptz not null default now()
);

create table otp_verifications (
  id bigserial primary key,
  candidate_id bigint not null references candidates on delete cascade,
  purpose text not null check (purpose in ('REG_EMAIL','REG_PHONE','RESUME')),
  code_hash text not null,
  expires_at timestamptz not null,
  attempts int not null default 0,
  consumed_at timestamptz,
  created_at timestamptz not null default now()
);

create table exams (
  id bigserial primary key,
  title text not null,
  duration_minutes int not null check (duration_minutes between 1 and 600),
  allow_back boolean not null default false,
  status text not null default 'DRAFT' check (status in ('DRAFT','PUBLISHED')),
  created_at timestamptz not null default now()
);

create table questions (
  id bigserial primary key,
  exam_id bigint not null references exams on delete cascade,
  type text not null check (type in ('MCQ','BLANK')),
  body text not null,
  position int not null,
  marks int not null default 1 check (marks > 0),
  accepted_answers text[]
);

create table options (
  id bigserial primary key,
  question_id bigint not null references questions on delete cascade,
  body text not null,
  position int not null,
  is_correct boolean not null default false
);

create table invitations (
  id bigserial primary key,
  candidate_id bigint not null references candidates on delete cascade,
  exam_id bigint not null references exams,
  token_hash text not null unique,
  expires_at timestamptz not null,
  revoked_at timestamptz,
  created_at timestamptz not null default now()
);
create unique index one_live_invitation on invitations (candidate_id, exam_id) where revoked_at is null;

-- One session per candidate per exam, so a reissued link can never restart the timer.
create table exam_sessions (
  id bigserial primary key,
  candidate_id bigint not null references candidates on delete cascade,
  exam_id bigint not null references exams,
  invitation_id bigint not null references invitations,
  session_key_hash text not null,
  started_at timestamptz not null,
  deadline timestamptz not null,
  current_index int not null default 0,
  status text not null check (status in ('IN_PROGRESS','SUBMITTED','AUTO_SUBMITTED')),
  submitted_at timestamptz,
  score int,
  max_score int,
  unique (candidate_id, exam_id)
);

create table answers (
  session_id bigint not null references exam_sessions on delete cascade,
  question_id bigint not null references questions,
  option_id bigint references options,
  text_response text,
  saved_at timestamptz not null,
  primary key (session_id, question_id)
);

create table proctoring_events (
  id bigserial primary key,
  session_id bigint not null references exam_sessions on delete cascade,
  type text not null,
  occurred_at timestamptz not null default now(),
  review_decision text
);

create table audit_logs (
  id bigserial primary key,
  actor text not null,
  action text not null,
  subject text,
  at timestamptz not null default now()
);

create table dev_outbox (
  id bigserial primary key,
  channel text not null,
  recipient text not null,
  body text not null,
  sent_at timestamptz not null default now()
);
