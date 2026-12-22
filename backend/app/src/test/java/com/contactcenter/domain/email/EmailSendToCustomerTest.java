package com.contactcenter.domain.email;

import com.contactcenter.domain.customer.Customer;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.json.JsonMappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** BE-370: {@link EmailSendService#sendNewToCustomer} - adres z karty, escapowanie, 404/422, event z klientem. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("EmailSendService.sendNewToCustomer (BE-370)")
class EmailSendToCustomerTest {

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID AGENT_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID CUSTOMER_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

    @Mock private EmailMessageRepository emailMessageRepository;
    @Mock private EmailEventPublisher emailEventPublisher;
    @Mock private TenantService tenantService;
    @Mock private EmailEncryptionService encryptionService;
    @Mock private EmailTemplateService emailTemplateService;
    @Mock private TemplateVariableResolver templateVariableResolver;
    @Mock private EmailAttachmentStorageService attachmentStorageService;
    @Mock private CustomerService customerService;

    private EmailSendServiceImpl service;

    @BeforeEach
    void setUp() throws Exception {
        service = spy(new EmailSendServiceImpl(emailMessageRepository, emailEventPublisher, tenantService,
                encryptionService, emailTemplateService, templateVariableResolver, attachmentStorageService,
                JsonMappers.legacy(), customerService, SmtpTimeouts.defaults()));
        doNothing().when(service).sendSmtp(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        doNothing().when(service).sendSmtp(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());

        Map<String, Object> config = new HashMap<>();
        config.put("email_smtp_host", "smtp.example.com");
        config.put("email_smtp_port", 587);
        config.put("email_smtp_ssl", false);
        config.put("email_imap_host", "imap.example.com");
        config.put("email_imap_port", 993);
        config.put("email_imap_ssl", true);
        config.put("email_username", "agent@example.com");
        config.put("email_password", "ENC");
        when(tenantService.findTenantEntity(TENANT_ID))
                .thenReturn(Optional.of(Tenant.builder().id(TENANT_ID).config(config).build()));
        when(encryptionService.decrypt(anyString())).thenReturn("pw");
        when(emailMessageRepository.save(any(EmailMessage.class))).thenAnswer(inv -> {
            EmailMessage m = inv.getArgument(0);
            m.setId(UUID.randomUUID());
            return Optional.of(m);
        });
    }

    private Customer customerWithEmails(String... emails) {
        Customer c = new Customer();
        c.setCustomerId(CUSTOMER_ID);
        c.setTenantId(TENANT_ID);
        c.setEmail(new ArrayList<>(List.of(emails)));
        return c;
    }

    private static final String ADDR_RE = "karta@example.com";

    @Test
    @DisplayName("mobile: brak toAddress -> pierwszy poprawny adres z karty (sam adres, bez nazwy); event z customerId")
    void textWithoutAddress_usesFirstDeliverableCardAddress() throws Exception {
        when(customerService.findById(CUSTOMER_ID, TENANT_ID))
                .thenReturn(Optional.of(customerWithEmails("zly adres", "Jan Kowalski <karta@example.com>", "inny@example.com")));

        EmailMessage sent = service.sendNewToCustomer(TENANT_ID, CUSTOMER_ID, null, "Temat", "Treść", AGENT_ID, null);

        assertThat(sent.getToAddress()).isEqualTo(ADDR_RE);
        verify(emailEventPublisher).publishSent(sent, AGENT_ID, CUSTOMER_ID);
    }

    @Test
    @DisplayName("mobile: podany toAddress z karty (trim, bez wielkosci liter) -> uzyty adres z karty")
    void textWithAddressOnCard_isUsed() {
        when(customerService.findById(CUSTOMER_ID, TENANT_ID))
                .thenReturn(Optional.of(customerWithEmails("pierwszy@example.com", "Drugi@Example.com")));

        EmailMessage sent = service.sendNewToCustomer(TENANT_ID, CUSTOMER_ID, "  drugi@example.COM ", "T", "t", AGENT_ID, null);

        assertThat(sent.getToAddress()).isEqualTo("Drugi@Example.com");
    }

    @Test
    @DisplayName("mobile: toAddress spoza karty -> 422, bez SMTP i bez zapisu")
    void textWithAddressNotOnCard_unprocessable() throws Exception {
        when(customerService.findById(CUSTOMER_ID, TENANT_ID))
                .thenReturn(Optional.of(customerWithEmails("karta@example.com")));

        assertThatThrownBy(() -> service.sendNewToCustomer(TENANT_ID, CUSTOMER_ID, "obcy@evil.example", "T", "t",
                AGENT_ID, null)).isInstanceOf(BusinessValidationException.class);

        verify(service, never()).sendSmtp(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(emailMessageRepository, never()).save(any());
    }

    @Test
    @DisplayName("mobile: HTML w tresci escapowany, nowe linie -> <br>; text/plain ma ORYGINALNY tekst z nowymi liniami")
    void escapesHtmlBodyAndKeepsNewlinesInPlainPart() throws Exception {
        when(customerService.findById(CUSTOMER_ID, TENANT_ID))
                .thenReturn(Optional.of(customerWithEmails("karta@example.com")));
        String text = "<script>alert(1)</script> & \"q\"\r\nlinia 2\n\nakapit";

        service.sendNewToCustomer(TENANT_ID, CUSTOMER_ID, null, "T", text, AGENT_ID, null);

        ArgumentCaptor<EmailMessage> saved = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailMessageRepository).save(saved.capture());
        assertThat(saved.getValue().getBodyHtml())
                .isEqualTo("&lt;script&gt;alert(1)&lt;/script&gt; &amp; &quot;q&quot;<br>linia 2<br><br>akapit");
        ArgumentCaptor<String> plain = ArgumentCaptor.forClass(String.class);
        verify(service).sendSmtp(any(), anyString(), anyString(), anyString(), anyString(), anyString(), anyString(),
                isNull(), isNull(), anyList(), plain.capture());
        assertThat(plain.getValue()).isEqualTo("<script>alert(1)</script> & \"q\"\nlinia 2\n\nakapit");
    }

    @Test
    @DisplayName("mobile: znaki nowej linii w temacie sa usuwane (header injection)")
    void stripsNewlinesFromSubject() {
        when(customerService.findById(CUSTOMER_ID, TENANT_ID))
                .thenReturn(Optional.of(customerWithEmails("karta@example.com")));

        EmailMessage sent = service.sendNewToCustomer(TENANT_ID, CUSTOMER_ID, null, "A\r\nBcc: x@y.pl", "t", AGENT_ID, null);

        assertThat(sent.getSubject()).isEqualTo("A Bcc: x@y.pl");
    }

    @Test
    @DisplayName("mobile: klient nieznany / cudzy tenant / zanonimizowany -> 404, bez SMTP i eventu")
    void unknownCustomer_notFound() throws Exception {
        when(customerService.findById(CUSTOMER_ID, TENANT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.sendNewToCustomer(TENANT_ID, CUSTOMER_ID, null, "T", "t", AGENT_ID, null))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(service, never()).sendSmtp(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verifyNoInteractions(emailEventPublisher);
    }

    @Test
    @DisplayName("mobile: klient bez adresu e-mail albo tylko z niepoprawnymi -> 422, bez SMTP")
    void customerWithoutDeliverableEmail_unprocessable() throws Exception {
        for (Customer c : List.of(customerWithEmails(), customerWithEmails("zly adres", "a@b.pl\r\nBcc: x@y.pl", " "))) {
            when(customerService.findById(CUSTOMER_ID, TENANT_ID)).thenReturn(Optional.of(c));
            assertThatThrownBy(() -> service.sendNewToCustomer(TENANT_ID, CUSTOMER_ID, null, "T", "t", AGENT_ID, null))
                    .isInstanceOf(BusinessValidationException.class);
        }
        verify(service, never()).sendSmtp(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    // ---- web: bodyHtml + customerId ----

    @Test
    @DisplayName("REGRESJA WEB: HTML + customerId + DRUGI adres klienta -> odbiorca i tresc bez zmian, kontakt z klientem")
    void webHtml_keepsChosenAddressAndHtmlUnchanged() throws Exception {
        when(customerService.findById(CUSTOMER_ID, TENANT_ID))
                .thenReturn(Optional.of(customerWithEmails("pierwszy@example.com", "drugi@example.com")));
        String html = "<p><b>Dzień dobry</b> &amp; miło</p>";

        EmailMessage sent = service.sendNewLinkedToCustomer(TENANT_ID, CUSTOMER_ID, "drugi@example.com", "T", html,
                AGENT_ID, null);

        assertThat(sent.getToAddress()).isEqualTo("drugi@example.com");
        assertThat(sent.getBodyHtml()).isEqualTo(html);
        verify(service).sendSmtp(any(), anyString(), anyString(), eq("drugi@example.com"), eq("T"), eq(html),
                anyString(), isNull(), isNull(), anyList());
        verify(service, never()).sendSmtp(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(emailEventPublisher).publishSent(sent, AGENT_ID, CUSTOMER_ID);
    }

    @Test
    @DisplayName("web: dowolny poprawny adres (nawet spoza karty) jak na develop; klient musi istniec (404)")
    void webHtml_anyAddressAllowedButCustomerMustExist() throws Exception {
        when(customerService.findById(CUSTOMER_ID, TENANT_ID))
                .thenReturn(Optional.of(customerWithEmails("karta@example.com")));
        EmailMessage sent = service.sendNewLinkedToCustomer(TENANT_ID, CUSTOMER_ID, "reczny@example.com", "T", "<p>x</p>",
                AGENT_ID, null);
        assertThat(sent.getToAddress()).isEqualTo("reczny@example.com");

        when(customerService.findById(CUSTOMER_ID, TENANT_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.sendNewLinkedToCustomer(TENANT_ID, CUSTOMER_ID, "reczny@example.com", "T",
                "<p>x</p>", AGENT_ID, null)).isInstanceOf(ResourceNotFoundException.class);
    }
}
