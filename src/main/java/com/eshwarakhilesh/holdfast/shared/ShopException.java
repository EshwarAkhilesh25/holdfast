package com.eshwarakhilesh.holdfast.shared;

import org.springframework.http.HttpStatus;

/** A rule of the shop was broken. The message is written for the person using it. */
public class ShopException extends RuntimeException {
  private final HttpStatus status;

  public ShopException(HttpStatus status, String message) {
    super(message);
    this.status = status;
  }

  public static ShopException notFound(String what) {
    return new ShopException(HttpStatus.NOT_FOUND, what + " not found");
  }

  public static ShopException conflict(String message) {
    return new ShopException(HttpStatus.CONFLICT, message);
  }

  public HttpStatus status() {
    return status;
  }
}
