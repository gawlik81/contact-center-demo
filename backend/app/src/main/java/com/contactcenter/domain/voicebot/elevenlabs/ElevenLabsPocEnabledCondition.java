package com.contactcenter.domain.voicebot.elevenlabs;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Reads the flag with the same binding as {@link ElevenLabsPocProperties}; an unparsable value stops startup. */
class ElevenLabsPocEnabledCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return Binder.get(context.getEnvironment())
                .bind("elevenlabs.poc.enabled", Boolean.class)
                .orElse(false);
    }
}
