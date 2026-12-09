package com.contactcenter.domain.voicebot.elevenlabs;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Kill switch on AND the deprecated PoC flag on; an unparsable PoC flag stops startup. */
class ElevenLabsPocBridgeCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        Binder binder = Binder.get(context.getEnvironment());
        return binder.bind("voicebot.platform.enabled", Boolean.class).orElse(true)
                && binder.bind("elevenlabs.poc.enabled", Boolean.class).orElse(false);
    }
}
