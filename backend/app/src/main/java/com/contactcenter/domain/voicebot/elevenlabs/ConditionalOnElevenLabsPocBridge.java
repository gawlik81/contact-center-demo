package com.contactcenter.domain.voicebot.elevenlabs;

import org.springframework.context.annotation.Conditional;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Only for the PoC endpoints that authenticate with the old global {@code elevenlabs.poc.*} secrets (tool, post-call):
 * the bean exists with the kill switch on AND {@code elevenlabs.poc.enabled=true}, so that an unconfigured platform
 * exposes no such route.
 *
 * @deprecated TODO(BE-325/BE-326/BE-333): replaced by routes with the tenant in the path and per-tenant secrets.
 */
@Deprecated(since = "BE-323")
@Documented
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Conditional(ElevenLabsPocBridgeCondition.class)
public @interface ConditionalOnElevenLabsPocBridge {
}
