package com.sniptext.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.otlp.OtlpMetricsExportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.sun.net.httpserver.HttpServer;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.registry.otlp.OtlpMeterRegistry;

/** 지표 전송 설정 (application.yml의 management). 실제 설정 파일을 읽어 확인하고, 바깥 대신 로컬 서버로 받는다. */
class MetricsExportTest {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withInitializer(new ConfigDataApplicationContextInitializer())
		.withConfiguration(AutoConfigurations.of(MetricsAutoConfiguration.class, OtlpMetricsExportAutoConfiguration.class));

	private final BlockingQueue<Received> received = new LinkedBlockingQueue<>();
	private HttpServer server;

	private record Received(String path, String authorization, String body) {
	}

	@BeforeEach
	void startServer() throws IOException {
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.createContext("/", exchange -> {
			// 본문은 프로토콜 버퍼지만 이름과 태그는 글자 그대로 들어 있다
			received.add(new Received(exchange.getRequestURI().getPath(),
				exchange.getRequestHeaders().getFirst("Authorization"),
				new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1)));
			exchange.sendResponseHeaders(200, -1);
			exchange.close();
		});
		server.start();
	}

	@AfterEach
	void stopServer() {
		server.stop(0);
	}

	@Test
	@DisplayName("설정이 없으면 지표를 바깥으로 보내지 않는다 (로컬·테스트)")
	void disabledByDefault() {
		runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(OtlpMeterRegistry.class));
	}

	@Test
	@DisplayName("서버 설정을 넣으면 정한 주소로 인증값과 환경 이름을 붙여 보낸다")
	void exportsWithAuthorizationAndEnvironment() throws InterruptedException {
		runner.withPropertyValues(
			"METRICS_EXPORT_ENABLED=true",
			"METRICS_EXPORT_URL=http://localhost:" + server.getAddress().getPort() + "/otlp/v1/metrics",
			"METRICS_EXPORT_AUTH=Basic dGVzdA==",
			"SPRING_PROFILES_ACTIVE=dev"
		).run(context -> {
			assertThat(context).hasSingleBean(OtlpMeterRegistry.class);
			context.getBean(MeterRegistry.class).timer("http.server.requests").record(Duration.ofMillis(200));
		});

		// 레지스트리는 닫힐 때 남은 지표를 한 번 보낸다
		Received request = received.poll(10, TimeUnit.SECONDS);
		assertThat(request).isNotNull();
		assertThat(request.path()).isEqualTo("/otlp/v1/metrics");
		assertThat(request.authorization()).isEqualTo("Basic dGVzdA==");
		assertThat(request.body()).contains("http.server.requests", "env", "dev");
	}

}
