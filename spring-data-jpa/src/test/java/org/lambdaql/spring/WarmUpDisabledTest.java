package org.lambdaql.spring;

import org.junit.jupiter.api.Test;
import org.lambdaql.spring.sample.SampleApplication;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@code lambdaql.warm-up.enabled=false} turns the start-up warm-up off (ROADMAP D86). */
@SpringBootTest(classes = SampleApplication.class, properties = "lambdaql.warm-up.enabled=false")
@ActiveProfiles("test")
class WarmUpDisabledTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void noWarmUpBean() {
        assertEquals(false, context.containsBean("lambdaQlWarmUp"));
    }
}
