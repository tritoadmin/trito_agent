# Local LM Studio AI Agent (Spring Boot + Spring AI)

로컬 PC에서 실행 중인 **LM Studio**와 **Spring Boot / Spring AI**를 연동한 AI Agent 기본 프로젝트입니다.

## 1. 사전 준비 (LM Studio)
1. LM Studio에서 Tool Calling(함수 호출)을 지원하는 모델(예: `qwen2.5-7b-instruct`)을 다운로드합니다.
2. **Developer / Local Server** 탭에서 모델을 로드한 뒤 서버를 시작합니다 (`http://localhost:1234`).
3. `src/main/resources/application-local.yml`의 `spring.ai.openai.chat.options.model` 값을 LM Studio의 **Model Identifier**와 일치시킵니다.

## 2. 실행 방법
```bash
./gradlew bootRun
```
*(Gradle Wrapper가 없는 로컬 환경에서는 설치된 Gradle로 `gradle bootRun`을 실행하거나 IDE에서 `LocalAgentApplication`을 실행하세요.)*

## 3. API 테스트 예시

### 일반 질의 (`POST /api/agent/ask`)
```bash
curl -X POST http://localhost:8080/api/agent/ask \
  -H "Content-Type: application/json" \
  -d '{"conversationId": "session-1", "message": "지금 몇 시야? 그리고 ai-worker 서비스 상태도 확인해줘."}'
```

### SSE 스트리밍 (`GET /api/agent/stream`)
```bash
curl -N "http://localhost:8080/api/agent/stream?message=로컬%20LLM%20장점%203가지"
```
