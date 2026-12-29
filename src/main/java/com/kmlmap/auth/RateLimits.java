package com.kmlmap.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * The limits of the account endpoints, kept per email address, per IP address or per account. The email
 * limits can be changed with MAIL_LIMIT_PER_ADDRESS and MAIL_LIMIT_PER_IP (emails per hour).
 */
@Component
public class RateLimits {

    public RateLimits(@Value("${app.auth.mail-limit-per-address:5}") int mailPerAddress,
                      @Value("${app.auth.mail-limit-per-ip:30}") int mailPerIp) {
        this.mailByAddress = new RateLimiter("emails requested for this address", mailPerAddress, Duration.ofHours(1));
        this.mailByIp = new RateLimiter("email requests from your network", mailPerIp, Duration.ofHours(1));
    }

    /** Failed sign-ins for one email address: 5 in 15 minutes, then that address waits. */
    public final RateLimiter loginByEmail = new RateLimiter("failed sign-in attempts for this account", 5,
            Duration.ofMinutes(15));
    /** Failed sign-ins from one IP address (guessing many accounts). */
    public final RateLimiter loginByIp = new RateLimiter("failed sign-in attempts from your network", 30,
            Duration.ofMinutes(15));
    /** Emails sent to one address (registration, verification, password reset). */
    public final RateLimiter mailByAddress;
    /** Email requests from one IP address. */
    public final RateLimiter mailByIp;
    /** Wrong "current password" answers of a signed-in account. */
    public final RateLimiter passwordCheckByUser = new RateLimiter("wrong password attempts", 10,
            Duration.ofMinutes(15));
    /** Token checks (verification and reset links) from one IP address. */
    public final RateLimiter tokenByIp = new RateLimiter("link checks from your network", 60, Duration.ofMinutes(15));
}
