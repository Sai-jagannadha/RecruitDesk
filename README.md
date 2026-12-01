# RecruitDesk

RecruitDesk is an online recruitment exam platform. Students register through a link, HR shortlists them,
and accepted candidates take a timed exam with photo checks that HR reviews.

> **Status:** works on a local computer for testing. It is **not ready for real candidates**.
> It sends no real email or SMS, and it does not match faces automatically.
> See [Before using real candidate data](#before-using-real-candidate-data).

## Contents

- [Features](#features)
- [How it works](#how-it-works)
- [Setup](#setup)
- [Run the app](#run-the-app)
- [Try it from start to finish](#try-it-from-start-to-finish)
- [Exam rules](#exam-rules)
- [Identity checks and their limits](#identity-checks-and-their-limits)
- [Troubleshooting](#troubleshooting)
- [For developers](#for-developers)
- [Not built yet](#not-built-yet)
- [Before using real candidate data](#before-using-real-candidate-data)

## Features

**For HR**

- Dashboard with registration and exam counts
- Candidate list with branch and status filters: accept, reject or delete
- Exams with multiple-choice and fill-in-the-blank questions
- Question bank with search and filters by type and topic
- Personal exam links with a start deadline, for one or many candidates, with reissue
- Automatic scores
- Review screen with the candidate's photos and flags in time order

**For candidates**

- Registration with a camera photo, verified by email and phone codes
- Entry checks before the exam: consent, both codes and a new photo
- One question at a time, with a countdown
- Answers saved during the exam
- Resume after losing the session, without resetting the timer

## How it works

1. A student registers and verifies their email and phone.
2. HR accepts or rejects the registration.
3. HR creates an exam, publishes it and invites accepted candidates.
4. The candidate opens their link, completes the entry checks and selects **Start exam**.
5. The exam is submitted by the candidate, or automatically when time ends.
6. HR checks the score, photos and flags, then marks the session **Cleared** or **Concern**.

## Setup

### What you need

| Tool | Version |
| --- | --- |
| Java (JDK) | 21 or newer |
| Maven | 3.9 |
| Node.js | 20 |
| PostgreSQL | 16, running on your computer |

These steps were tried on macOS only. Run all commands from the project's main folder.

### First time only

1. Download the project.

   ```bash
   git clone https://github.com/Sai-jagannadha/RecruitDesk.git
   ```

   ```bash
   cd RecruitDesk
   ```

2. Create the two databases. `recruiter` holds your data. `recruiter_test` is used by the tests.

   ```bash
   createdb recruiter
   ```

   ```bash
   createdb recruiter_test
   ```

3. Create your settings file.

   ```bash
   cp -n backend/.env.example backend/.env
   ```

4. Open `backend/.env` and set `APP_ADMIN_PASSWORD` to a strong password.
   With `APP_ADMIN_EMAIL`, it creates your first HR login when the backend starts.
   If you leave it empty, no HR account is created. **Never upload `backend/.env`.**

   If your PostgreSQL needs another user or password, set `DB_USER` and `DB_PASSWORD` there too.

5. Install the frontend packages.

   ```bash
   npm --prefix frontend install
   ```

## Run the app

Use two terminal windows and keep both open.

**Terminal 1: backend**

```bash
sh backend/run-dev.sh
```

**Terminal 2: frontend**

```bash
npm --prefix frontend run dev
```

Database tables are created automatically. To stop a server, press `Ctrl+C` in its terminal.

| Page | Address |
| --- | --- |
| Home | http://localhost:5173 |
| Candidate registration | http://localhost:5173/register |
| HR portal | http://localhost:5173/hr |
| Development outbox | http://localhost:5173/dev/outbox |

**HR login:** the email is `APP_ADMIN_EMAIL` (`hr@recruiter.test` in the example file) and the
password is the one you set. Candidates have no password. They use one-time codes and a personal link.

### The development outbox

No real messages are sent during development. Verification codes and exam links appear in the
development outbox, newest first. Select **Refresh** to load new ones.

**Testing only:** anyone who can open it can read every code and exam link. Never put a development
server on a public network.

## Try it from start to finish

Your browser will ask for camera access. Allow it.

1. **Register.** Open the registration page, accept the notice, fill in test details and take a photo.
2. **Verify.** Open the outbox in a **new tab**, then enter the email and phone codes.
   Keep the registration tab open.
3. **Accept.** Log in to the HR portal, open **Candidates** and select **Accept**.
4. **Add a question.** Open **Question bank** and add one.
5. **Create the exam.** Open **Exams**, create an exam, add questions from the bank or write new ones,
   then select **Publish exam**. A published exam cannot be changed.
6. **Invite.** In **Candidates**, tick the student, choose the exam and start deadline, then send.
7. **Take the exam.** Open the exam link from the outbox. Complete the entry checks and select
   **Start exam**.
8. **Review.** In the HR portal, open **Results** to see the score. Select **Open** to review photos and flags.

## Exam rules

| Rule | What happens |
| --- | --- |
| Timer | Starts at **Start exam**. The default is 60 minutes, and the server controls it. |
| Exam link | Opening it does not use it up. It must be started before the deadline. |
| One session | Only one browser holds the active session. |
| Going back | Blocked unless HR allows it for that exam. |
| Saving | Answers are saved as they are given. Late answers are rejected. |
| Auto-submit | Saved answers are submitted when time ends, even if the browser is closed. |
| Resume | The candidate repeats the entry checks. The timer keeps running. |
| Entry checks | Valid for 30 minutes. A reissued link needs new checks. |
| Snapshots | 5 per exam by default (0 to 30), at random times chosen by the server. |
| Flags | Tab switches, missed snapshots and camera failures are recorded. None of them ends the exam. |
| Scoring | Blank answers ignore capital letters and extra spaces. There is no pass mark or negative marking. |
| Question bank | Adding to an exam makes a copy, so later bank changes do not alter the exam. |

## Identity checks and their limits

**HR compares photos by eye. There is no automatic face match and no liveness check.**

- A candidate who passes both codes can start even if the photo shows someone else.
  HR can only review it; nothing blocks the start.
- The software does not detect a photo or video held up to the camera.
- A second phone, a helper or anything off camera is not reliably caught.
- A flag is not proof of cheating.

## Troubleshooting

| Problem | What to do |
| --- | --- |
| `Failed setting boot class path` | `JAVA_HOME` points to a damaged JDK. Reinstall it or point to a working one. On macOS, `run-dev.sh` tries the Java inside Android Studio if yours does not start. |
| Port 8080 or 5173 is already in use | Stop the other program, or the earlier copy of this app, then start again. |
| Database connection error | Check that PostgreSQL is running, the database exists, and the settings in `backend/.env` are right. |
| Cannot log in to HR | After 5 failed attempts, wait 15 minutes. Editing `.env` does not change the password of an account that already exists. |
| No code appears | Open the development outbox and select **Refresh**. |
| Code is rejected | Codes last 10 minutes and allow 5 tries. Wait 30 seconds before asking for another. Each code type is limited to 5 an hour. |
| Camera does not open | Allow camera access in your browser and system settings, and close other apps using the camera. |
| App will not start without the `dev` profile | This is expected. No real email or SMS service is connected yet. |

## For developers

**Built with:** React and TypeScript (Vite), Spring Boot 3.5, PostgreSQL 16 and Flyway.

```text
backend/
  src/main/java/com/recruiter/     API, exam rules and security
  src/main/resources/db/migration/ database changes
  src/test/                        backend tests
  .env.example                     settings template
frontend/
  src/                             HR portal and candidate screens
```

**Backend tests.** These **erase and reuse the `recruiter_test` database**. They don't touch `recruiter`.
If your PostgreSQL needs a password, update
`backend/src/test/resources/application-test.properties` locally.

```bash
mvn -f backend/pom.xml test
```

**Frontend type check and build.** There are no automated frontend tests yet.

```bash
npm --prefix frontend run build
```

## Not built yet

- Real email and SMS delivery
- Automatic face matching and liveness detection
- Head-movement and multiple-person detection
- Deleting an exam
- Production deployment setup

## Before using real candidate data

- [ ] Connect real email and SMS services. No real `MessageSender` exists yet.
- [ ] Get the consent notice approved. The current wording is a draft.
- [ ] Set `RETENTION_DAYS`. At `0`, photos are kept until HR deletes the candidate.
- [ ] Offer another route for candidates who cannot use a camera.
- [ ] Serve over HTTPS and set secure session cookies.
- [ ] Add rate limits on public endpoints.
- [ ] Back up the database and protect the photo folder.
- [ ] Test real cameras in the browsers your candidates will use.
- [ ] Load test with the expected number of simultaneous candidates.
