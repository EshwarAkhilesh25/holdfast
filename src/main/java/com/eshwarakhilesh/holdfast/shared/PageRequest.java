package com.eshwarakhilesh.holdfast.shared;

import org.springframework.http.HttpStatus;

public record PageRequest(int page, int size) {
  public PageRequest {
    if (page < 0 || page > 100_000 || size < 1 || size > 100) {
      throw new ShopException(HttpStatus.BAD_REQUEST, "page starts at 0 and size is 1 to 100");
    }
  }

  public int offset() {
    return page * size;
  }
}
