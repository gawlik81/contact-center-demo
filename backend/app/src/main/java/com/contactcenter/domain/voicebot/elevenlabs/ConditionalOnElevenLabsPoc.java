package com.contactcenter.domain.voicebot.elevenlabs;

import org.springframework.context.annotation.Conditional;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The bean exists only when the PoC is enabled. Use this on every PoC bean (also the controllers of BE-306/307)
 * instead of {@code @ConditionalOnProperty(havingValue = "true")}: that one compares text, so {@code 1}, {@code yes}
 * or {@code on} would bind {@code enabled=true} in {@link ElevenLabsPocProperties} and still create no beans.
 */
@Documented
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Conditional(ElevenLabsPocEnabledCondition.class)
public @interface ConditionalOnElevenLabsPoc {
}
