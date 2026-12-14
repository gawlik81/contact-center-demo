package com.contactcenter.infrastructure.logging;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The XML of the first Spring context stays in the test JVM for later ones, so a logger cut off from the root in any
 * profile hides its events from appenders that tests attach to the root (failures depending on test class order).
 */
@DisplayName("logback-spring.xml: application logs reach the root appenders")
class LogbackAdditivityTest {

    @Test
    @DisplayName("only the frontend logger is cut off from the root, in every profile")
    void onlyFrontendLoggerIsNotAdditive() throws Exception {
        List<String> notAdditive = new ArrayList<>();
        try (InputStream xml = getClass().getResourceAsStream("/logback-spring.xml")) {
            NodeList loggers = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml)
                    .getElementsByTagName("logger");
            for (int i = 0; i < loggers.getLength(); i++) {
                Element logger = (Element) loggers.item(i);
                if ("false".equals(logger.getAttribute("additivity"))) {
                    notAdditive.add(logger.getAttribute("name"));
                }
            }
        }
        assertThat(notAdditive).containsExactly("fe.contact-center");
    }
}
