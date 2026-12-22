package com.contactcenter.domain.customer;

import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.mockito.Mockito.mock;

/**
 * Test bridge for DB-130: {@code CustomerRepository} / {@code CustomerServiceImpl} are package-private, so tests of
 * other packages (the e-mail consumer) get the REAL customer lock ({@code lockActiveForShare}) through this class.
 */
public final class CustomerLockTestSupport {

    private CustomerLockTestSupport() {
    }

    /** JPA entity needed by the repository. */
    public static Class<?> entityType() {
        return Customer.class;
    }

    /** Registers the real repository and service (transactional proxy) in a {@code JpaTestContext}. */
    public static void register(AnnotationConfigApplicationContext ctx) {
        ctx.register(CustomerRepository.class);
        ctx.registerBean(CustomerServiceImpl.class,
                () -> new CustomerServiceImpl(ctx.getBean(CustomerRepository.class), mock(RabbitTemplate.class)));
    }
}
