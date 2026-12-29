package com.eshwarakhilesh.holdfast.accounts;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/** The person behind a request, as kept in the session. */
public class SignedIn implements UserDetails, CredentialsContainer {
  private final UUID id;
  private final String email;
  private final String name;
  private final boolean admin;
  private String passwordHash;

  SignedIn(UUID id, String email, String name, String passwordHash, boolean admin) {
    this.id = id;
    this.email = email;
    this.name = name;
    this.passwordHash = passwordHash;
    this.admin = admin;
  }

  public UUID id() {
    return id;
  }

  public String name() {
    return name;
  }

  public boolean admin() {
    return admin;
  }

  @Override
  public String getUsername() {
    return email;
  }

  @Override
  public String getPassword() {
    return passwordHash;
  }

  @Override
  public Collection<? extends GrantedAuthority> getAuthorities() {
    return admin ? List.of(new SimpleGrantedAuthority("ROLE_ADMIN")) : List.of();
  }

  /** Called after the password was checked, so the hash is never stored in a session. */
  @Override
  public void eraseCredentials() {
    passwordHash = null;
  }
}
