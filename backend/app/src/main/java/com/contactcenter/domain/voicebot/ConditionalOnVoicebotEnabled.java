package com.contactcenter.domain.voicebot;

import org.springframework.context.annotation.Conditional;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The bean exists unless the platform kill switch {@code voicebot.platform.enabled=false} is set (BE-323). Replaces the
 * PoC-only {@code ConditionalOnElevenLabsPoc}. Use it instead of {@code @ConditionalOnProperty}: the condition binds the
 * flag exactly as {@link VoicebotPlatformProperties} does, so {@code 0}/{@code off} cannot disagree with it.
 */
@Documented
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Conditional(VoicebotEnabledCondition.class)
public @interface ConditionalOnVoicebotEnabled {
}
