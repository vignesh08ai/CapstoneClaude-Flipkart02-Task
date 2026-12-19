package com.storefront.testsupport;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/** Full application context, MockMvc, and a real embedded PostgreSQL with Flyway applied. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
// API documentation is off by default (finding F5); tests that read it switch it on here.
@SpringBootTest(properties = "springdoc.api-docs.enabled=true")
@AutoConfigureMockMvc
@Import(EmbeddedPostgresConfig.class)
public @interface IntegrationTest {
}
