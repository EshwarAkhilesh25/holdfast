package com.eshwarakhilesh.holdfast.accounts;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import com.eshwarakhilesh.holdfast.shared.ShopException;

@Service
public class AccountService implements UserDetailsService {
  private static final int BCRYPT_LIMIT = 72;

  private final JdbcClient db;
  private final PasswordEncoder passwords;

  AccountService(JdbcClient db, PasswordEncoder passwords) {
    this.db = db;
    this.passwords = passwords;
  }

  public UUID register(String email, String name, String password) {
    return create(email, name, password, false);
  }

  /** There is no public way to become an administrator; see the README. */
  public UUID registerAdmin(String email, String name, String password) {
    return create(email, name, password, true);
  }

  private UUID create(String email, String name, String password, boolean admin) {
    if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_LIMIT) {
      throw new ShopException(HttpStatus.UNPROCESSABLE_CONTENT, "The password is too long");
    }
    UUID id = UUID.randomUUID();
    try {
      db.sql(
              """
              insert into accounts (id, email, name, password_hash, is_admin)
              values (:id, :email, :name, :hash, :admin)
              """)
          .param("id", id)
          .param("email", normalize(email))
          .param("name", name.strip())
          .param("hash", passwords.encode(password))
          .param("admin", admin)
          .update();
    } catch (DuplicateKeyException e) {
      throw ShopException.conflict("This email already has an account");
    }
    return id;
  }

  @Override
  public UserDetails loadUserByUsername(String email) {
    return db.sql("select id, email, name, password_hash, is_admin from accounts where email = :email")
        .param("email", normalize(email))
        .query(
            (row, n) ->
                new SignedIn(
                    row.getObject("id", UUID.class),
                    row.getString("email"),
                    row.getString("name"),
                    row.getString("password_hash"),
                    row.getBoolean("is_admin")))
        .optional()
        .orElseThrow(() -> new UsernameNotFoundException("unknown email"));
  }

  private static String normalize(String email) {
    return email.strip().toLowerCase(Locale.ROOT);
  }
}
