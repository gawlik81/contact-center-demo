package com.contactcenter.domain.tenant;

import com.contactcenter.domain.tenant.ResolvedTwilioAccount.Source;
import com.contactcenter.infrastructure.config.TwilioProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Optional;
import java.util.UUID;

/** See {@link TwilioAccountResolver}. Reads the tenant row through the RLS-aware repository (GUC set from the argument). */
@Component
class TwilioAccountResolverImpl implements TwilioAccountResolver {

    private final TenantTwilioConfigRepository configRepository;
    private final TwilioProperties twilioProperties;

    TwilioAccountResolverImpl(TenantTwilioConfigRepository configRepository, TwilioProperties twilioProperties) {
        this.configRepository = configRepository;
        this.twilioProperties = twilioProperties;
    }

    @Override
    public Optional<ResolvedTwilioAccount> resolve(UUID tenantId) {
        Optional<ResolvedTwilioAccount> own = configRepository.findByTenantId(tenantId)
                .filter(TwilioAccountResolverImpl::isCompleteOwnAccount)
                .map(c -> new ResolvedTwilioAccount(Source.TENANT, c.getAccountSid(), c.getAuthToken(),
                        c.getApiKeySid(), c.getApiKeySecret(), c.getTwimlAppSid(),
                        c.getPushCredentialSidFcm(), c.getPushCredentialsProvisionedAt()));
        if (own.isPresent()) {
            return own;
        }
        if (!StringUtils.hasText(twilioProperties.getAccountSid())) {
            return Optional.empty();
        }
        return Optional.of(new ResolvedTwilioAccount(Source.GLOBAL, twilioProperties.getAccountSid(),
                twilioProperties.getAuthToken(), twilioProperties.getApiKeySid(), twilioProperties.getApiKeySecret(),
                twilioProperties.getTwimlAppSid(), null, null));
    }

    /** Same rule as {@code TwilioTelephonyAdapter}: API key trio, or Account SID + auth token. */
    private static boolean isCompleteOwnAccount(TenantTwilioConfig c) {
        return StringUtils.hasText(c.getAccountSid())
                && ((StringUtils.hasText(c.getApiKeySid()) && StringUtils.hasText(c.getApiKeySecret()))
                || StringUtils.hasText(c.getAuthToken()));
    }
}
