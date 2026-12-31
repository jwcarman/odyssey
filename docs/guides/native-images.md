---
description: What Odyssey registers for GraalVM native images, and what you still have to check.
---
# Native Images

Odyssey ships the GraalVM hints for its own types, and Spring Boot applies them when it builds a
native image. There is nothing to configure.

Your event types are different. Odyssey reads and writes them with Jackson, and it learns their
classes at run time, from the `Class` you pass to `stream(...)`. Spring finds types that appear in a
controller's signature; an event type that appears nowhere else may need a hint of its own:

```java
@Configuration
@RegisterReflectionForBinding(OrderEvent.class)
class NativeHints {}
```

`@RegisterReflectionForBinding` is in `org.springframework.aot.hint.annotation`.

Test the native image itself, by publishing and receiving at least one event of each type. A
missing hint does not show up on the JVM.
