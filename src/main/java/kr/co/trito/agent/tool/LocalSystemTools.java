package kr.co.trito.agent.tool;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

@Slf4j
@Component
public class LocalSystemTools {

    private final RestClient restClient;
    private final Map<String, String> serviceHealthUrls;

    public LocalSystemTools(
            @Value("${agent.tools.timeout-seconds:5}") int timeoutSeconds,
            @Value("#{${agent.tools.service-urls:{'lmstudio':'http://www.trito.co.kr:1234/v1/models','qdrant':'http://www.trito.co.kr:6333/api/v2/heartbeat'}}}")
            Map<String, String> serviceHealthUrls
    ) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(timeoutSeconds));
        requestFactory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));

        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .build();
        this.serviceHealthUrls = serviceHealthUrls;
    }

    @Tool(description = "현재 로컬 시스템의 날짜와 시간을 yyyy-MM-dd HH:mm:ss 형식으로 조회합니다.")
    public String getCurrentDateTime() {
        String now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        log.debug("[Tool] getCurrentDateTime -> {}", now);
        return now;
    }

    @Tool(description = "지정한 서비스명 또는 host:port의 실제 연결 상태를 확인합니다.")
    public String checkLocalServiceStatus(
            @ToolParam(description = "서비스 이름(예: lmstudio, chromadb) 또는 host:port(예: localhost:1234)") String serviceName
    ) {
        log.debug("[Tool] checkLocalServiceStatus({})", serviceName);
        if (serviceName == null || serviceName.isBlank()) {
            return "서비스 이름이 비어 있습니다.";
        }

        String key = serviceName.trim();
        try {
            // 1) 설정된 HTTP 헬스체크 URL이 있으면 실제 HTTP 요청으로 확인
            String healthUrl = serviceHealthUrls.get(key.toLowerCase());
            if (healthUrl != null) {
                var response = restClient.get().uri(healthUrl).retrieve().toBodilessEntity();
                return String.format("Service [%s] (%s) -> UP (HTTP %d)",
                        key, healthUrl, response.getStatusCode().value());
            }

            // 2) host:port 형식이 들어오면 TCP 소켓 연결로 확인
            if (key.contains(":")) {
                String[] parts = key.split(":", 2);
                String host = parts[0].trim();
                int port = Integer.parseInt(parts[1].trim());
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(host, port), 2000);
                    return String.format("Endpoint [%s:%d] -> UP (TCP reachable)", host, port);
                }
            }

            return String.format("Service [%s]의 헬스체크 URL이 설정되어 있지 않습니다. 등록된 서비스: %s 또는 host:port 형식으로 입력하세요.",
                    key, serviceHealthUrls.keySet());
        } catch (Exception e) {
            log.warn("[Tool] checkLocalServiceStatus 실패 ({}): {}", key, e.getMessage());
            return String.format("Service [%s] -> DOWN (%s)", key, e.getMessage());
        }
    }

    @Tool(description = "지정한 도시 또는 지역의 현재 날씨(기온, 체감온도, 풍속, 기상 상태)를 조회합니다.")
    public String getWeather(
            @ToolParam(description = "날씨를 조회할 도시 또는 지역명 (예: Gunpo, Seoul, Suwon, 군포, 서울)") String location
    ) {
        log.debug("[Tool] getWeather({})", location);
        if (location == null || location.isBlank()) {
            return "조회할 도시 또는 지역명을 입력해 주세요.";
        }

        String queryLocation = normalizeLocation(location.trim());

        try {
            // 1) Open-Meteo Geocoding API로 위도/경도 조회
            JsonNode geoRoot = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .scheme("https")
                            .host("geocoding-api.open-meteo.com")
                            .path("/v1/search")
                            .queryParam("name", queryLocation)
                            .queryParam("count", 1)
                            .queryParam("language", "ko")
                            .queryParam("format", "json")
                            .build())
                    .retrieve()
                    .body(JsonNode.class);

            JsonNode results = geoRoot == null ? null : geoRoot.path("results");
            if (results == null || !results.isArray() || results.isEmpty()) {
                return String.format("'%s'(입력: '%s') 위치의 좌표 정보를 찾을 수 없습니다.", queryLocation, location);
            }

            JsonNode first = results.get(0);
            double lat = first.path("latitude").asDouble();
            double lon = first.path("longitude").asDouble();
            String resolvedName = first.path("name").asText(queryLocation);
            String country = first.path("country").asText("");

            // 2) 현재 날씨 조회
            JsonNode weatherRoot = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .scheme("https")
                            .host("api.open-meteo.com")
                            .path("/v1/forecast")
                            .queryParam("latitude", lat)
                            .queryParam("longitude", lon)
                            .queryParam("current", "temperature_2m,apparent_temperature,weather_code,wind_speed_10m")
                            .queryParam("timezone", "Asia/Seoul")
                            .build())
                    .retrieve()
                    .body(JsonNode.class);

            JsonNode current = weatherRoot == null ? null : weatherRoot.path("current");
            if (current == null || current.isMissingNode()) {
                return String.format("[%s] 현재 날씨 데이터를 가져오지 못했습니다.", resolvedName);
            }

            double temp = current.path("temperature_2m").asDouble();
            double apparent = current.path("apparent_temperature").asDouble();
            double wind = current.path("wind_speed_10m").asDouble();
            int code = current.path("weather_code").asInt(-1);

            return String.format(
                    "[%s (%s)] 현재 날씨: %s, 기온: %.1f°C, 체감: %.1f°C, 풍속: %.1f km/h",
                    resolvedName,
                    country.isBlank() ? "위치확인" : country,
                    describeWeatherCode(code),
                    temp,
                    apparent,
                    wind
            );
        } catch (Exception e) {
            log.warn("[Tool] getWeather 실패 ({}): {}", location, e.getMessage());
            return String.format("[%s] 날씨 조회 중 오류가 발생했습니다: %s", location, e.getMessage());
        }
    }

    private String normalizeLocation(String raw) {
        // 한글 지역명이 지오코딩에서 잘 잡히도록 일부 대표 지역 보정
        return switch (raw) {
            case "군포", "군포시" -> "Gunpo";
            case "서울", "서울시", "서울특별시" -> "Seoul";
            case "수원", "수원시" -> "Suwon";
            case "성남", "성남시" -> "Seongnam";
            case "안양", "안양시" -> "Anyang";
            case "부산", "부산시", "부산광역시" -> "Busan";
            case "인천", "인천시", "인천광역시" -> "Incheon";
            default -> raw;
        };
    }

    private String describeWeatherCode(int code) {
        return switch (code) {
            case 0 -> "맑음";
            case 1, 2 -> "대체로 맑음/구름 조금";
            case 3 -> "흐림";
            case 45, 48 -> "안개";
            case 51, 53, 55 -> "이슬비";
            case 61, 63, 65 -> "비";
            case 71, 73, 75, 77 -> "눈";
            case 80, 81, 82 -> "소나기";
            case 85, 86 -> "눈 소나기";
            case 95, 96, 99 -> "뇌우";
            default -> "코드 " + code;
        };
    }
}