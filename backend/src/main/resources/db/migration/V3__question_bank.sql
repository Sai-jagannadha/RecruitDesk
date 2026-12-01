-- Reusable questions. Adding one to an exam copies it, so changing the bank never changes an exam.
create table bank_questions (
  id bigserial primary key,
  type text not null check (type in ('MCQ','BLANK')),
  body text not null,
  topic text,
  marks int not null default 1 check (marks > 0),
  accepted_answers text[],
  created_at timestamptz not null default now()
);

create table bank_options (
  id bigserial primary key,
  question_id bigint not null references bank_questions on delete cascade,
  body text not null,
  position int not null,
  is_correct boolean not null default false
);

alter table questions add column source_bank_id bigint references bank_questions on delete set null;
create unique index one_copy_per_exam on questions (exam_id, source_bank_id) where source_bank_id is not null;
