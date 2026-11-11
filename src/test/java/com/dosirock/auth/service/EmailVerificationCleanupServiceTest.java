package com.dosirock.auth.service;

import com.dosirock.auth.domain.EmailVerification;
import com.dosirock.auth.domain.VerificationPurpose;
import com.dosirock.auth.repository.EmailVerificationRepository;
import com.dosirock.global.config.SchedulingConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

// 실제 PostgreSQL에서 목적별 만료 이력 삭제와 유효한 인증 정보 보존 검증
@SpringBootTest
@Transactional
class EmailVerificationCleanupServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-11T01:00:00Z");

    @Autowired
    private EmailVerificationCleanupService cleanupService;
    @Autowired
    private EmailVerificationRepository repository;

    // 만료 경계 검증용 Clock
    @MockitoBean
    private Clock clock;

    // 정리 기준 시각 고정, 테스트 데이터와 삭제 결과는 테스트 종료 시 함께 롤백
    @BeforeEach
    void 정리_기준_시각_준비() {
        when(clock.instant()).thenReturn(NOW);
    }

    // 만료 시각과 같은 순간부터 토큰 미발급 가입 이력 삭제, 유효한 코드 이력 유지 확인
    @Test
    @DisplayName("회원가입 인증 코드의 만료 경계에서 이력 삭제와 유효 이력 유지")
    void 회원가입_인증_코드의_만료_경계에서_이력_삭제와_유효_이력_유지() {
        EmailVerification expired = 인증_이력_저장(VerificationPurpose.SIGNUP, NOW.minusSeconds(1));
        EmailVerification atBoundary = 인증_이력_저장(VerificationPurpose.SIGNUP, NOW);
        EmailVerification valid = 인증_이력_저장(VerificationPurpose.SIGNUP, NOW.plusSeconds(1));

        cleanupService.deleteExpiredVerifications();

        assertThat(repository.existsById(expired.getId())).isFalse();
        assertThat(repository.existsById(atBoundary.getId())).isFalse();
        assertThat(repository.existsById(valid.getId())).isTrue();
    }

    // 인증 코드가 만료돼도 유효한 토큰은 유지하고 확인 후 정확히 5분부터 삭제 확인
    @Test
    @DisplayName("회원가입 토큰의 유효기간 보존과 정확히 5분 경과 시 삭제")
    void 회원가입_토큰의_유효기간_보존과_정확히_5분_경과_시_삭제() {
        EmailVerification valid = 인증_이력_저장(VerificationPurpose.SIGNUP, NOW.minusSeconds(1));
        valid.markVerified(NOW.minusSeconds(299), "test-signup-token-hash");
        EmailVerification atBoundary = 인증_이력_저장(VerificationPurpose.SIGNUP, NOW.minusSeconds(1));
        atBoundary.markVerified(NOW.minusSeconds(300), "test-signup-token-hash");
        repository.flush();

        cleanupService.deleteExpiredVerifications();

        assertThat(repository.existsById(valid.getId())).isTrue();
        assertThat(repository.existsById(atBoundary.getId())).isFalse();
    }

    // V4 적용 전 확인 시각만 저장되고 회원가입 토큰이 없는 기존 이력의 삭제 확인
    @Test
    @DisplayName("회원가입 토큰이 없는 기존 인증 완료 이력의 만료 후 삭제")
    void 회원가입_토큰이_없는_기존_인증_완료_이력의_만료_후_삭제() {
        EmailVerification verification = 인증_이력_저장(VerificationPurpose.SIGNUP, NOW.minusSeconds(1));
        verification.markVerified(NOW.minusSeconds(60), null);
        repository.flush();

        cleanupService.deleteExpiredVerifications();

        assertThat(repository.existsById(verification.getId())).isFalse();
    }

    // 비밀번호 재설정은 확인 완료 여부와 관계없이 최초 코드 만료 시각 기준의 삭제 확인
    @Test
    @DisplayName("비밀번호 재설정 이력의 최초 코드 만료 기준 삭제")
    void 비밀번호_재설정_이력의_최초_코드_만료_기준_삭제() {
        EmailVerification unverified = 인증_이력_저장(VerificationPurpose.PASSWORD_RESET, NOW.minusSeconds(1));
        EmailVerification verified = 인증_이력_저장(VerificationPurpose.PASSWORD_RESET, NOW);
        verified.markVerified(NOW.minusSeconds(60), null);
        EmailVerification valid = 인증_이력_저장(VerificationPurpose.PASSWORD_RESET, NOW.plusSeconds(1));
        repository.flush();

        cleanupService.deleteExpiredVerifications();

        assertThat(repository.existsById(unverified.getId())).isFalse();
        assertThat(repository.existsById(verified.getId())).isFalse();
        assertThat(repository.existsById(valid.getId())).isTrue();
    }

    // 스케줄링 설정의 기본 활성화와 테스트용 명시적 비활성화 확인
    @Test
    @DisplayName("스케줄링 기본 활성화와 false 설정 시 자동 실행 비활성화")
    void 스케줄링_기본_활성화와_false_설정_시_자동_실행_비활성화() {
        ApplicationContextRunner contextRunner = new ApplicationContextRunner()
                .withUserConfiguration(SchedulingConfig.class);

        contextRunner.run(context ->
                assertThat(context).hasSingleBean(ScheduledAnnotationBeanPostProcessor.class));
        contextRunner.withPropertyValues("app.scheduling.enabled=false")
                .run(context ->
                        assertThat(context).doesNotHaveBean(ScheduledAnnotationBeanPostProcessor.class));
    }

    // 지정한 만료 시각을 가진 독립적인 테스트 인증 이력 저장
    private EmailVerification 인증_이력_저장(VerificationPurpose purpose, Instant expiresAt) {
        return repository.saveAndFlush(
                new EmailVerification(
                        "cleanup-" + UUID.randomUUID() + "@example.com",
                        purpose,
                        "test-code-hash",
                        expiresAt,
                        expiresAt.minusSeconds(300)
                )
        );
    }
}
