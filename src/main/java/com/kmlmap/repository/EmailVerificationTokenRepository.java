package com.kmlmap.repository;

import com.kmlmap.entity.EmailVerificationToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface EmailVerificationTokenRepository extends JpaRepository<EmailVerificationToken, Long> {

    Optional<EmailVerificationToken> findByTokenHash(String tokenHash);

    /** The newest unused, unexpired email change of the account (its address is shown as "pending"). */
    Optional<EmailVerificationToken> findFirstByUserIdAndNewEmailIsNotNullAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(
            long userId, Instant now);

    /** Invalidates the open links of one kind: account verification (newEmail null) or email change. */
    @Modifying
    @Query("update EmailVerificationToken t set t.usedAt = :now where t.userId = :userId and t.usedAt is null "
            + "and ((:emailChange = true and t.newEmail is not null) or (:emailChange = false and t.newEmail is null))")
    int invalidateOpen(@Param("userId") long userId, @Param("emailChange") boolean emailChange,
                       @Param("now") Instant now);

    @Modifying
    @Query("delete from EmailVerificationToken t where t.expiresAt < :before")
    int deleteExpiredBefore(@Param("before") Instant before);
}
