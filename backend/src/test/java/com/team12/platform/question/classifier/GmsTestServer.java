package com.team12.platform.question.classifier;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class GmsTestServer implements AutoCloseable {
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final CountDownLatch OPEN_GATE = new CountDownLatch(0);

	private final List<Request> requests = new ArrayList<>();
	private final ExecutorService handlers = Executors.newVirtualThreadPerTaskExecutor();
	private final HttpServer server = startServer();
	private volatile Function<JsonNode, String> reviewResponse;
	private volatile int chatStatus = 200;
	private volatile boolean invalidClassification;
	private volatile boolean invalidEmbedding;
	private volatile String embeddingModelOverride;
	private volatile Function<JsonNode, CountDownLatch> chatGate = ignored -> OPEN_GATE;

	String baseUrl() {
		return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
	}

	void reset() {
		synchronized (requests) {
			requests.clear();
		}
		reviewResponse = null;
		chatStatus = 200;
		invalidClassification = false;
		invalidEmbedding = false;
		embeddingModelOverride = null;
		chatGate = ignored -> OPEN_GATE;
	}

	void respondToReview(Function<JsonNode, String> response) {
		reviewResponse = response;
	}

	void setChatStatus(int status) {
		chatStatus = status;
	}

	void returnInvalidClassification() {
		invalidClassification = true;
	}

	void overrideEmbeddingModel(String name) {
		embeddingModelOverride = name;
	}

	void returnInvalidEmbedding() {
		invalidEmbedding = true;
	}

	void pauseChatUntil(CountDownLatch gate) {
		pauseChatUntil(ignored -> gate);
	}

	void pauseChatUntil(Function<JsonNode, CountDownLatch> gate) {
		chatGate = gate;
	}

	@Override
	public void close() {
		server.stop(0);
		handlers.shutdownNow();
	}

	private HttpServer startServer() {
		try {
			HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.setExecutor(handlers);
			server.createContext("/v1/chat/completions", exchange -> respond(exchange, true));
			server.createContext("/v1/embeddings", exchange -> respond(exchange, false));
			server.start();
			return server;
		} catch (IOException exception) {
			throw new UncheckedIOException(exception);
		}
	}

	List<Request> requests() {
		synchronized (requests) {
			return List.copyOf(requests);
		}
	}

	private void respond(HttpExchange exchange, boolean chat) throws IOException {
		try (exchange) {
			JsonNode body = JSON.readTree(exchange.getRequestBody());
			synchronized (requests) {
				requests.add(new Request(body, exchange.getRequestHeaders().getFirst("Authorization")));
			}
			if (chat) {
				waitForChatGate(body);
			}
			int status = chat ? chatStatus : 200;
			JsonNode response = status == 429 ? JSON.readTree("""
				{"error":{"message":"rate limit","type":"rate_limit_error","code":"rate_limit_exceeded"}}
				""") : chat ? classifications(body) : embeddings(body);
			byte[] data = response.toString().getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().set("Content-Type", "application/json");
			exchange.sendResponseHeaders(status, data.length);
			exchange.getResponseBody().write(data);
		}
	}

	private void waitForChatGate(JsonNode body) throws IOException {
		try {
			if (!chatGate.apply(body).await(15, TimeUnit.SECONDS)) {
				throw new IOException("테스트에서 판별 응답을 재개하지 않았습니다.");
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IOException(exception);
		}
	}

	private JsonNode classifications(JsonNode body) {
		if (reviewResponse != null && body.path("messages").get(1).path("content").stringValue().contains("\"q1\"")) {
			return completion(reviewResponse.apply(body));
		}
		var inputs = chatInputs(body);
		var inner = JSON.createObjectNode();
		var results = inner.putArray("results");
		for (JsonNode input : inputs.reversed()) {
			results.addObject().put("id", invalidClassification ? 1 : input.path("id").intValue())
				.put("isQuestion", !input.path("text").stringValue().contains("응원"));
		}
		return completion(inner.toString());
	}

	private JsonNode completion(String content) {
		var response = JSON.createObjectNode().put("id", "chatcmpl-test").put("object", "chat.completion")
			.put("created", 1).put("model", "gpt-4o-mini");
		response.putArray("choices").addObject().put("index", 0).put("finish_reason", "stop")
			.putObject("message").put("role", "assistant").put("content", content);
		return response;
	}

	static List<JsonNode> chatInputs(JsonNode body) {
		return List.copyOf(JSON.readTree(body.path("messages").get(1).path("content").stringValue()).values());
	}

	private JsonNode embeddings(JsonNode body) {
		String model = embeddingModelOverride == null ? body.path("model").stringValue() : embeddingModelOverride;
		var response = JSON.createObjectNode().put("object", "list").put("model", model);
		response.putObject("usage").put("prompt_tokens", 5).put("total_tokens", 5);
		var data = response.putArray("data");
		var inputs = body.path("input");
		for (int index = inputs.size() - 1; index >= 0; index--) {
			var embedding = data.addObject().put("object", "embedding").put("index", index).putArray("embedding");
			int hot = inputs.get(index).stringValue().contains("주차") ? 1 : 0;
			int dimensions = invalidEmbedding ? 2 : 1536;
			for (int coordinate = 0; coordinate < dimensions; coordinate++) {
				if (inputs.get(index).stringValue().contains("공유 일정") && coordinate < 2) {
					embedding.add(coordinate == 0 ? 0.4 : Math.sqrt(0.84));
				} else {
					embedding.add(hot == coordinate ? 1.0 : 0.0);
				}
			}
		}
		return response;
	}

	record Request(JsonNode body, String authorization) {
	}
}
