package com.eshwarakhilesh.holdfast.accounts;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AccountController {
  record Registration(
      @NotBlank(message = "Enter your email")
          @Email(message = "Enter a full email address")
          @Size(max = 254, message = "This is too long")
          String email,
      @NotBlank(message = "Enter your name") @Size(max = 100, message = "This is too long")
          String name,
      @NotBlank(message = "Choose a password")
          @Size(min = 8, message = "Use at least 8 characters")
          String password) {}

  record Credentials(
      @NotBlank(message = "Enter your email") String email,
      @NotBlank(message = "Enter your password") String password) {}

  record Me(String email, String name, boolean admin) {}

  private final AccountService accounts;
  private final SignInLimit limit;
  private final AuthenticationManager authentication;
  private final SecurityContextRepository contexts;

  AccountController(
      AccountService accounts,
      SignInLimit limit,
      AuthenticationManager authentication,
      SecurityContextRepository contexts) {
    this.accounts = accounts;
    this.limit = limit;
    this.authentication = authentication;
    this.contexts = contexts;
  }

  @PostMapping("/api/accounts")
  @ResponseStatus(HttpStatus.CREATED)
  Me register(
      @Valid @RequestBody Registration body,
      HttpServletRequest request,
      HttpServletResponse response) {
    accounts.register(body.email(), body.name(), body.password());
    return signIn(new Credentials(body.email(), body.password()), request, response);
  }

  @PostMapping("/api/session")
  Me signIn(
      @Valid @RequestBody Credentials body,
      HttpServletRequest request,
      HttpServletResponse response) {
    limit.count(body.email());
    Authentication result =
        authentication.authenticate(
            UsernamePasswordAuthenticationToken.unauthenticated(body.email(), body.password()));
    limit.reset(body.email());
    // A new session id at sign-in, so an id planted earlier in the browser is worthless.
    if (request.getSession(false) != null) {
      request.changeSessionId();
    }
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(result);
    SecurityContextHolder.setContext(context);
    contexts.saveContext(context, request, response);
    return describe((SignedIn) result.getPrincipal());
  }

  @GetMapping("/api/session")
  Me me(@AuthenticationPrincipal SignedIn user) {
    return describe(user);
  }

  private static Me describe(SignedIn user) {
    return new Me(user.getUsername(), user.name(), user.admin());
  }
}
