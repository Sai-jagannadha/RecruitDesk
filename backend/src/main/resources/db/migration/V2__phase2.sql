alter table otp_verifications drop constraint otp_verifications_purpose_check;
alter table otp_verifications add constraint otp_verifications_purpose_check
  check (purpose in ('REG_EMAIL','REG_PHONE','RESUME','ENTRY_EMAIL','ENTRY_PHONE'));

alter table exams add column snapshot_count int not null default 5 check (snapshot_count between 0 and 30);

alter table exam_sessions add column review_decision text check (review_decision in ('CLEARED','CONCERN'));
alter table exam_sessions add column reviewed_by text;
alter table exam_sessions add column reviewed_at timestamptz;

-- One row per entry attempt. A row is used once, to start or to resume, and then kept for HR review.
create table entry_checks (
  id bigserial primary key,
  invitation_id bigint not null references invitations on delete cascade,
  candidate_id bigint not null references candidates on delete cascade,
  consent_at timestamptz not null,
  email_verified_at timestamptz,
  phone_verified_at timestamptz,
  photo_file text,
  photo_taken_at timestamptz,
  used_at timestamptz,
  session_id bigint references exam_sessions on delete cascade
);

-- Planned times are chosen by the server and never sent to the candidate.
create table snapshots (
  id bigserial primary key,
  session_id bigint not null references exam_sessions on delete cascade,
  planned_at timestamptz not null,
  captured_at timestamptz,
  photo_file text
);
