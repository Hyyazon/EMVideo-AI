package com.hyya.emvideoai;

import com.hyya.emvideoai.config.RocketMqConfiguration;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.message.Message;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringJUnitConfig(RocketMqConfiguration.class)
@TestPropertySource(properties = {
        "app.rocketmq.enabled=true",
        "app.rocketmq.name-server=127.0.0.1:19876",
        "app.rocketmq.producer-group=emvideo-smoke-producer",
        "app.rocketmq.send-timeout-ms=3000"
})
@EnabledIfSystemProperty(
        named = "emvideo.rocketmq.smoke-test",
        matches = "true"
)
class RocketMqSmokeTest {

    @Autowired
    private DefaultMQProducer producer;

    @Test
    void shouldSendMessage() throws Exception {

        Message message = new Message(
                "emvideo-smoke-test",
                "SMOKE",
                UUID.randomUUID().toString(),
                "Hello from Spring"
                        .getBytes(StandardCharsets.UTF_8)
        );

        SendResult result = producer.send(message);

        assertNotNull(result);

        assertEquals(
                SendStatus.SEND_OK,
                result.getSendStatus()
        );

        System.out.println(result);
    }
}