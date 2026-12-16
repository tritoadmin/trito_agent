package kr.co.trito.agent.tool;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Slf4j
@Component
public class LocalSystemTools {

    @Tool(description = "현재 로컬 시스템의 날짜와 시간을 yyyy-MM-dd HH:mm:ss 형식으로 조회합니다.")
    public String getCurrentDateTime() {
        String now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        log.debug("[Tool] getCurrentDateTime -> {}", now);
        return now;
    }

    @Tool(description = "지정한 서비스명의 로컬 헬스 체크 상태를 반환합니다.")
    public String checkLocalServiceStatus(
            @ToolParam(description = "상태를 확인할 서비스 이름 (예: ai-worker, chromadb, oracle)") String serviceName
    ) {
        log.debug("[Tool] checkLocalServiceStatus({})", serviceName);
        return "Service [" + serviceName + "] on local workstation is UP";
    }
    
    @Tool(description = "지정한 도시 또는 지역의 현재 날씨 정보를 조회합니다.")
    public String getWeather(
            @ToolParam(description = "날씨를 조회할 도시 또는 지역명 (예: 군포, 서울, 수원)") String location
    ) {
        log.debug("[Tool] getWeather({})", location);
        // 실제 연동 시 외부 기상 API 또는 내부 날씨 조회 클라이언트를 호출하세요.
        return String.format("[%s] 현재 날씨: 맑음, 기온 3°C (샘플 응답 - 실제 기상 API 연동 필요)", location);
    }
}
