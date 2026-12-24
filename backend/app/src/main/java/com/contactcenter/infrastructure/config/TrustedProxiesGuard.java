package com.contactcenter.infrastructure.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * BE-354 (review N3): on the {@code prod} profile a WARN at startup when {@code SERVER_TRUSTED_PROXIES} is not set, i.e.
 * when {@code X-Forwarded-For} is honoured from EVERY private address (the default of {@code application.yml}: loopback
 * and RFC 1918 networks). Anyone who can reach the backend port from such an address can then forge the client IP and
 * walk around the per-IP login limit.
 *
 * <p>Only a warning, not a refusal to start, on purpose: the local demo runs on the {@code prod} profile and relies on the
 * default (nginx in the docker bridge), and an existing deployment must not stop starting after an upgrade. A real
 * production deployment sets {@code SERVER_TRUSTED_PROXIES} to the subnet of its reverse proxy (DEPLOYMENT.md, section
 * "Adres klienta za reverse proxy").
 */
@Slf4j
@Component
@Profile("prod")
class TrustedProxiesGuard implements BeanFactoryPostProcessor, EnvironmentAware {

    static final String PROPERTY = "SERVER_TRUSTED_PROXIES";

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        String configured = environment.getProperty(PROPERTY, "").trim();
        if (configured.isEmpty()) {
            log.warn("[ClientIp] SERVER_TRUSTED_PROXIES is not set: X-Forwarded-For is trusted from EVERY private address "
                    + "(loopback and RFC 1918). Make sure the backend port is not reachable from outside the proxy, and "
                    + "set SERVER_TRUSTED_PROXIES to the proxy subnet in production (DEPLOYMENT.md).");
        }
    }
}
