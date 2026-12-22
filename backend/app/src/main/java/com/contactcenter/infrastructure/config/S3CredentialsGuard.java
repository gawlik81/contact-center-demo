package com.contactcenter.infrastructure.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * BE-388: on the {@code prod} profile the application does not start with a missing, blank or public default
 * ({@code minioadmin}) {@code S3_ACCESS_KEY} or {@code S3_SECRET_KEY}. Both properties have the public fallback in
 * {@code application.yml} and {@link S3Properties}; a MinIO running on the same defaults exposes the recordings to
 * anyone who knows the (public) value.
 *
 * <p>No minimum length and no endpoint check on purpose: AWS-managed S3 (20-char access key ids, any endpoint) and
 * MinIO with short keys must both work.
 *
 * <p>A {@link BeanFactoryPostProcessor}, so it fails before any bean exists. The value is never logged or put into
 * an exception message.
 *
 * <p>{@code s3.allow-default-credentials=true} lets the defaults through with a warning. It exists only for the
 * local demo, which runs on the {@code prod} profile with the stock MinIO credentials.
 */
@Slf4j
@Component
@Profile("prod")
class S3CredentialsGuard implements BeanFactoryPostProcessor, EnvironmentAware {

    static final String ACCESS_KEY_PROPERTY = "s3.access-key";
    static final String SECRET_KEY_PROPERTY = "s3.secret-key";
    static final String ALLOW_DEFAULT_PROPERTY = "s3.allow-default-credentials";

    private static final String PUBLIC_DEFAULT = "minioadmin";

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        String accessProblem = check(ACCESS_KEY_PROPERTY);
        String secretProblem = check(SECRET_KEY_PROPERTY);
        if (accessProblem == null && secretProblem == null) {
            return;
        }
        String details = describe(accessProblem, secretProblem);
        if (environment.getProperty(ALLOW_DEFAULT_PROPERTY, Boolean.class, false)) {
            log.warn("[S3] {}: allowed only because {}=true. Recordings are reachable by anyone who knows the "
                    + "public default credentials. Local demo only.", details, ALLOW_DEFAULT_PROPERTY);
            return;
        }
        throw new IllegalStateException(details + ". The prod profile needs its own S3 credentials: set "
                + "S3_ACCESS_KEY and S3_SECRET_KEY (and the same values as MINIO_ACCESS_KEY / MINIO_SECRET_KEY "
                + "for the MinIO container). See DEPLOYMENT.md, section \"MinIO: S3_* (aplikacja) i MINIO_* "
                + "(kontener)\".");
    }

    private String check(String property) {
        String value = environment.getProperty(property, "").trim();
        if (value.isEmpty()) {
            return "is not set";
        }
        if (PUBLIC_DEFAULT.equals(value.toLowerCase(Locale.ROOT))) {
            return "is the public default";
        }
        return null;
    }

    private static String describe(String accessProblem, String secretProblem) {
        StringBuilder sb = new StringBuilder();
        if (accessProblem != null) {
            sb.append("S3_ACCESS_KEY ").append(accessProblem);
        }
        if (secretProblem != null) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append("S3_SECRET_KEY ").append(secretProblem);
        }
        return sb.toString();
    }
}
