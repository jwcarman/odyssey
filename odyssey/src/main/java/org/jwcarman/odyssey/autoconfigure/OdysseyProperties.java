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

import org.jwcarman.odyssey.core.Odyssey;
import org.jwcarman.odyssey.core.TtlPolicy;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;

/**
 * Configuration properties for Odyssey, bound under the {@code odyssey} prefix.
 *
 * <p>Two nested groups:
 *
 * <ul>
 *   <li>{@code odyssey.default-ttl.*} -- the {@link TtlPolicy} of handles opened with {@link
 *       Odyssey#stream(String, Class)}. Applications that want different TTL policies per stream
 *       should define {@link TtlPolicy} constants in their own code and pass them via {@link
 *       Odyssey#stream(String, Class, TtlPolicy)}.
 *   <li>{@code odyssey.sse.*} -- SSE-specific settings ({@code timeout}, {@code keep-alive}).
 * </ul>
 *
 * @param defaultTtl the TTL policy of handles opened without one
 * @param sse SSE-specific settings (emitter timeout and keep-alive interval)
 */
@ConfigurationProperties(prefix = "odyssey")
public record OdysseyProperties(
    @NestedConfigurationProperty TtlPolicy defaultTtl,
    @NestedConfigurationProperty SseProperties sse) {}
