package com.eshwarakhilesh.holdfast;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;

/** Connects tests, and the demo shop, to a temporary PostgreSQL server of their own. */
public class TestDatabase implements ApplicationContextInitializer<ConfigurableApplicationContext> {

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    try {
      EmbeddedPostgres server = EmbeddedPostgres.start();
      context
          .getEnvironment()
          .getPropertySources()
          .addFirst(
              new MapPropertySource(
                  "temporary-database",
                  Map.of(
                      "spring.datasource.url", server.getJdbcUrl("postgres", "postgres"),
                      "spring.datasource.username", "postgres",
                      "spring.datasource.password", "postgres")));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
