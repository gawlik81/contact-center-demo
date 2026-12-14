package com.contactcenter.domain.voicebot;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Kill switch, default on; an empty value also means on (as in {@link VoicebotPlatformProperties}). */
class VoicebotEnabledCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return Binder.get(context.getEnvironment())
                .bind("voicebot.platform.enabled", Boolean.class)
                .orElse(true);
    }
}
