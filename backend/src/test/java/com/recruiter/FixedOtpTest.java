package com.recruiter;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(properties = "app.fixed-otp=123456")
@ActiveProfiles("test")
class FixedOtpTest {
    @Autowired Db db;
    @Autowired OtpService otp;
    private long candidate;

    @BeforeEach
    void clean() {
        assertEquals("recruiter_test", db.one("select current_database() as d").get("d"));
        db.exec("truncate candidates, exams, bank_questions, audit_logs, dev_outbox restart identity cascade");
        candidate = db.insert("insert into candidates (name, phone, email, branch, status, registration_token_hash) "
                + "values ('T','9000000000','t@test.local','Mech','UNVERIFIED','h')");
    }

    @Test
    void theFixedCodeWorksForEveryKindOfCodeButOnlyOncePerIssue() {
        for (String purpose : new String[] {"REG_EMAIL", "REG_PHONE", "ENTRY_EMAIL", "ENTRY_PHONE"}) {
            assertThrows(ApiException.class, () -> otp.verify(candidate, purpose, "123456"), "nothing issued yet");
            otp.issue(candidate, purpose, "EMAIL", "t@test.local");
            assertDoesNotThrow(() -> otp.verify(candidate, purpose, "123456"), purpose);
            assertThrows(ApiException.class, () -> otp.verify(candidate, purpose, "123456"), "already used");
        }
    }

    @Test
    void wrongCodesStillFailAndTheAttemptLimitStillApplies() {
        otp.issue(candidate, "REG_EMAIL", "EMAIL", "t@test.local");
        // A wrong code that cannot collide with the random one.
        String real = ((String) db.one("select body from dev_outbox").get("body")).replaceAll("\\D", "");
        String wrong = real.equals("000000") ? "111111" : "000000";
        for (int i = 0; i < OtpService.MAX_ATTEMPTS; i++) {
            assertThrows(ApiException.class, () -> otp.verify(candidate, "REG_EMAIL", wrong));
        }
        assertThrows(ApiException.class, () -> otp.verify(candidate, "REG_EMAIL", "123456"));
    }

    @Test
    void itIsRefusedOutsideDevelopmentAndWhenMalformed() {
        var production = new MockEnvironment();
        assertThrows(IllegalStateException.class, () -> OtpService.checkFixedCode("123456", production));
        var dev = new MockEnvironment();
        dev.setActiveProfiles("dev");
        assertEquals("123456", OtpService.checkFixedCode("123456", dev));
        assertEquals("", OtpService.checkFixedCode("", production));
        assertThrows(IllegalStateException.class, () -> OtpService.checkFixedCode("12", dev));
    }
}
