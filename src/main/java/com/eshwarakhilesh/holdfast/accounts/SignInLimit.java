package com.eshwarakhilesh.holdfast.accounts;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import com.eshwarakhilesh.holdfast.HoldfastProperties;
import com.eshwarakhilesh.holdfast.shared.ShopException;

/**
 * Stops password guessing. An attempt is counted before the password is checked, in one statement,
 * so guesses that arrive at the same moment are all counted.
 */
@Component
class SignInLimit {
  private final JdbcClient db;
  private final HoldfastProperties properties;
  private final Clock clock;

  SignInLimit(JdbcClient db, HoldfastProperties properties, Clock clock) {
    this.db = db;
    this.properties = properties;
    this.clock = clock;
  }

  void count(String email) {
    OffsetDateTime now = OffsetDateTime.now(clock);
    int attempts =
        db.sql(
                """
                insert into sign_in_attempts as a (email_hash, attempts, since)
                values (:hash, 1, :now)
                on conflict (email_hash) do update set
                  attempts = case when a.since <= :old then 1 else a.attempts + 1 end,
                  since = case when a.since <= :old then :now else a.since end
                returning attempts
                """)
            .param("hash", hash(email))
            .param("now", now)
            .param("old", now.minus(properties.signInWindow()))
            .query(Integer.class)
            .single();
    if (attempts > properties.maxSignInAttempts()) {
      throw new ShopException(
          HttpStatus.TOO_MANY_REQUESTS,
          "Too many attempts. Try again in %d minutes"
              .formatted(properties.signInWindow().toMinutes()));
    }
  }

  void reset(String email) {
    db.sql("delete from sign_in_attempts where email_hash = :hash")
        .param("hash", hash(email))
        .update();
  }

  private static String hash(String email) {
    try {
      byte[] text = email.strip().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
