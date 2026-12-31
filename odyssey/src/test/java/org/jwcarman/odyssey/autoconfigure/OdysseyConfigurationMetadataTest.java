/*
 * Copyright © 2026 James Carman
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.jwcarman.odyssey.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.RecordComponent;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.jwcarman.odyssey.core.TtlPolicy;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The metadata file is written by hand, so these tests are what keeps it true. */
@DisplayNameGeneration(DisplayNameGenerator.ReplaceUnderscores.class)
class OdysseyConfigurationMetadataTest {

  private static final String DEFAULT_TTL = "odyssey.default-ttl.";
  private static final String SSE = "odyssey.sse.";

  @Configuration
  @EnableConfigurationProperties(OdysseyProperties.class)
  @PropertySource("classpath:odyssey-defaults.properties")
  static class PropertiesConfiguration {}

  private static Map<String, JsonNode> properties() throws IOException {
    try (InputStream in =
        OdysseyProperties.class
            .getClassLoader()
            .getResourceAsStream("META-INF/spring-configuration-metadata.json")) {
      assertThat(in).as("the configuration metadata resource").isNotNull();
      Map<String, JsonNode> byName = new HashMap<>();
      for (JsonNode property : JsonMapper.builder().build().readTree(in).get("properties")) {
        byName.put(property.get("name").asString(), property);
      }
      return byName;
    }
  }

  private static void addTypes(
      Map<String, String> types, String prefix, Class<? extends Record> type) {
    for (RecordComponent component : type.getRecordComponents()) {
      types.put(prefix + kebab(component.getName()), component.getType().getName());
    }
  }

  private static String kebab(String name) {
    return name.replaceAll("([a-z])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
  }

  @Nested
  class Listing {

    @Test
    void every_property_is_listed_with_its_type() throws Exception {
      Map<String, String> expected = new HashMap<>();
      addTypes(expected, DEFAULT_TTL, TtlPolicy.class);
      addTypes(expected, SSE, SseProperties.class);

      Map<String, String> listed = new HashMap<>();
      properties().forEach((name, property) -> listed.put(name, property.get("type").asString()));

      assertThat(listed).isEqualTo(expected);
    }

    @Test
    void every_property_has_a_description() throws Exception {
      assertThat(properties())
          .allSatisfy((name, property) ->
              assertThat(property.path("description").asString()).as(name).isNotBlank());
    }
  }

  @Nested
  class Defaults {

    @Test
    void the_listed_defaults_are_the_bound_defaults() throws Exception {
      Map<String, Duration> listed = new HashMap<>();
      properties()
          .forEach((name, property) ->
              listed.put(
                  name, DurationStyle.detectAndParse(property.get("defaultValue").asString())));

      new ApplicationContextRunner()
          .withUserConfiguration(PropertiesConfiguration.class)
          .run(context -> {
            OdysseyProperties bound = context.getBean(OdysseyProperties.class);
            assertThat(listed)
                .containsOnly(
                    Map.entry(DEFAULT_TTL + "entry-ttl", bound.defaultTtl().entryTtl()),
                    Map.entry(DEFAULT_TTL + "inactivity-ttl", bound.defaultTtl().inactivityTtl()),
                    Map.entry(DEFAULT_TTL + "retention-ttl", bound.defaultTtl().retentionTtl()),
                    Map.entry(SSE + "keep-alive", bound.sse().keepAlive()),
                    Map.entry(SSE + "timeout", bound.sse().timeout()));
          });
    }
  }
}
