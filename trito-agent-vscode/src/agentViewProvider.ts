import * as vscode from 'vscode';
import * as crypto from 'crypto';

const MAX_MESSAGE_LENGTH = 16_000;

interface WebviewIncomingMessage {
  type?: unknown;
  text?: unknown;
}

export class AgentViewProvider implements vscode.WebviewViewProvider {
  public static readonly viewType = 'tritoAgent.chatView';
  private view?: vscode.WebviewView;
  private readonly conversationId: string;
  private currentAbort?: AbortController;

  constructor(private readonly extensionUri: vscode.Uri) {
    this.conversationId = `vscode-${crypto.randomUUID().slice(0, 8)}`;
  }

  public resolveWebviewView(webviewView: vscode.WebviewView): void {
    this.view = webviewView;

    webviewView.webview.options = {
      enableScripts: true,
      localResourceRoots: [this.extensionUri]
    };

    webviewView.webview.html = this.getHtml(webviewView.webview);

    webviewView.onDidDispose(() => {
      this.currentAbort?.abort();
      this.currentAbort = undefined;
      this.view = undefined;
    });

    webviewView.webview.onDidReceiveMessage(async (rawMsg: WebviewIncomingMessage) => {
      if (!rawMsg || typeof rawMsg !== 'object') {
        return;
      }

      // 중단 요청 처리
      if (rawMsg.type === 'stopMessage') {
        if (this.currentAbort) {
          this.currentAbort.abort();
          this.postToWebview({ type: 'stopped' });
        }
        return;
      }

      if (rawMsg.type !== 'sendMessage') {
        return;
      }
      if (typeof rawMsg.text !== 'string') {
        return;
      }

      const text = rawMsg.text.trim();
      if (!text) {
        return;
      }

      if (text.length > MAX_MESSAGE_LENGTH) {
        this.postToWebview({
          type: 'error',
          error: `입력 길이가 최대 허용치(${MAX_MESSAGE_LENGTH}자)를 초과했습니다.`
        });
        return;
      }

      // 이전 스트림 요청이 있으면 먼저 중단
      this.currentAbort?.abort();
      const controller = new AbortController();
      this.currentAbort = controller;

      try {
        await this.handleStreamRequest(text, controller.signal);
      } finally {
        if (this.currentAbort === controller) {
          this.currentAbort = undefined;
        }
      }
    });
  }

  private resolveValidatedBaseUrl(): URL | undefined {
    const config = vscode.workspace.getConfiguration('tritoAgent');
    const raw = (config.get<string>('baseUrl', 'http://localhost:9090') ?? '').trim();

    if (!raw) {
      return undefined;
    }

    try {
      const parsed = new URL(raw);
      if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
        return undefined;
      }
      return parsed;
    } catch {
      return undefined;
    }
  }

  private async handleStreamRequest(message: string, signal: AbortSignal): Promise<void> {
    const baseUrlObj = this.resolveValidatedBaseUrl();
    if (!baseUrlObj) {
      this.postToWebview({
        type: 'error',
        error: '유효하지 않은 tritoAgent.baseUrl 설정입니다. http:// 또는 https:// 주소를 입력하세요.'
      });
      return;
    }

    const baseNormalized = baseUrlObj.toString().replace(/\/+$/, '');
    const url = new URL('/api/agent/stream', baseNormalized);
    // conversationId는 POST body로 전송 (URL 노출 방지)
    // message는 POST body로 전송 (URL 노출/길이 제한 방지)

    try {
      const response = await fetch(url.toString(), {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Accept: 'text/event-stream'
        },
        body: JSON.stringify({
          conversationId: this.conversationId,
          message
        }),
        signal
      });

      if (signal.aborted) {
        return;
      }

      if (!response.ok || !response.body) {
        this.postToWebview({
          type: 'error',
          error: `요청 실패 (HTTP ${response.status})`
        });
        return;
      }

      const reader = response.body.getReader();
      const decoder = new TextDecoder('utf-8');
      let buffer = '';

      while (true) {
        if (signal.aborted) {
          await reader.cancel().catch(() => {});
          return;
        }

        const { value, done } = await reader.read();
        if (done) {
          break;
        }

        buffer += decoder.decode(value, { stream: true });
        const events = buffer.split(/\r?\n\r?\n/);
        buffer = events.pop() ?? '';

        for (const evt of events) {
          const dataLines = evt
            .split(/\r?\n/)
            .filter((line) => line.startsWith('data:'))
            .map((line) => line.slice(5).trimStart());

          if (dataLines.length > 0) {
            this.postToWebview({
              type: 'chunk',
              text: dataLines.join('\n')
            });
          }
        }
      }

      if (signal.aborted) {
        return;
      }

      if (buffer.trim().length > 0) {
        this.postToWebview({ type: 'chunk', text: buffer.trim() });
      }

      this.postToWebview({ type: 'done' });
    } catch (err: unknown) {
      if (signal.aborted || (err instanceof Error && err.name === 'AbortError')) {
        return;
      }
      const errMsg = err instanceof Error ? err.message : '알 수 없는 통신 오류';
      this.postToWebview({ type: 'error', error: errMsg });
    }
  }

  private postToWebview(payload: Record<string, unknown>): void {
    this.view?.webview.postMessage(payload);
  }

  private getHtml(webview: vscode.Webview): string {
    const nonce = crypto.randomBytes(16).toString('base64url');
    const cspSource = webview.cspSource;

    return `<!DOCTYPE html>
<html lang="ko">
<head>
  <meta charset="UTF-8" />
  <meta http-equiv="Content-Security-Policy"
        content="default-src 'none'; style-src ${cspSource} 'nonce-${nonce}'; script-src 'nonce-${nonce}';" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Trito Agent</title>
  <style nonce="${nonce}">
    body {
      font-family: var(--vscode-font-family);
      font-size: var(--vscode-font-size);
      color: var(--vscode-foreground);
      background: var(--vscode-sideBar-background);
      margin: 0;
      padding: 8px;
      display: flex;
      flex-direction: column;
      height: 100vh;
      box-sizing: border-box;
    }
    #messages {
      flex: 1;
      overflow-y: auto;
      display: flex;
      flex-direction: column;
      gap: 8px;
      padding-bottom: 8px;
    }
    .msg {
      padding: 8px 10px;
      border-radius: 6px;
      white-space: pre-wrap;
      word-break: break-word;
      line-height: 1.45;
    }
    .msg.user {
      background: var(--vscode-button-background);
      color: var(--vscode-button-foreground);
      align-self: flex-end;
      max-width: 90%;
    }
    .msg.assistant {
      background: var(--vscode-editor-inactiveSelectionBackground);
      align-self: stretch;
    }
    .msg.error {
      background: var(--vscode-inputValidation-errorBackground);
      border: 1px solid var(--vscode-inputValidation-errorBorder);
      align-self: stretch;
    }
    #input-area {
      display: flex;
      gap: 6px;
      border-top: 1px solid var(--vscode-panel-border);
      padding-top: 8px;
    }
    textarea {
      flex: 1;
      resize: none;
      height: 54px;
      font-family: inherit;
      font-size: inherit;
      color: var(--vscode-input-foreground);
      background: var(--vscode-input-background);
      border: 1px solid var(--vscode-input-border, transparent);
      border-radius: 4px;
      padding: 6px;
      box-sizing: border-box;
    }
    button {
      padding: 0 12px;
      font-family: inherit;
      color: var(--vscode-button-foreground);
      background: var(--vscode-button-background);
      border: none;
      border-radius: 4px;
      cursor: pointer;
    }
    button:disabled {
      opacity: 0.5;
      cursor: default;
    }
  </style>
</head>
<body>
  <div id="messages"></div>
  <form id="input-area">
    <textarea id="prompt" maxlength="16000" placeholder="질문을 입력하세요 (Enter 전송, Shift+Enter 줄바꿈)"></textarea>
    <button id="sendBtn" type="submit">전송</button>\r\n    <button id="stopBtn" type="button" style="display:none;">중단</button>
  </form>

  <script nonce="${nonce}">
    const vscode = acquireVsCodeApi();
    const messagesEl = document.getElementById('messages');
    const formEl = document.getElementById('input-area');
    const promptEl = document.getElementById('prompt');
    const sendBtn = document.getElementById('sendBtn');\r\n    const stopBtn = document.getElementById('stopBtn');

    let currentAssistantEl = null;

    function appendBubble(role, initialText = '') {
      const div = document.createElement('div');
      div.className = 'msg ' + role;
      div.textContent = initialText;
      messagesEl.appendChild(div);
      messagesEl.scrollTop = messagesEl.scrollHeight;
      return div;
    }

    function setBusy(busy) {
      sendBtn.disabled = busy;
      promptEl.disabled = busy;
      stopBtn.style.display = busy ? '' : 'none';
    }

    formEl.addEventListener('submit', (e) => {
      e.preventDefault();
      const text = promptEl.value.trim();
      if (!text || sendBtn.disabled) return;

      appendBubble('user', text);
      currentAssistantEl = appendBubble('assistant', '');
      setBusy(true);
      promptEl.value = '';

      vscode.postMessage({ type: 'sendMessage', text });
    });

    stopBtn.addEventListener('click', () => {
      if (!sendBtn.disabled) return;
      vscode.postMessage({ type: 'stopMessage' });
    });

    promptEl.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
        e.preventDefault();
        formEl.requestSubmit();
      }
    });

    window.addEventListener('message', (event) => {
      const msg = event.data;
      if (!msg || typeof msg !== 'object') return;

      if (msg.type === 'chunk' && typeof msg.text === 'string' && currentAssistantEl) {
        currentAssistantEl.textContent += msg.text;
        messagesEl.scrollTop = messagesEl.scrollHeight;
      } else if (msg.type === 'stopped') {
        if (currentAssistantEl) {
          currentAssistantEl.textContent += '\n\n[사용자에 의해 중단됨]';
          messagesEl.scrollTop = messagesEl.scrollHeight;
        }
        currentAssistantEl = null;
        setBusy(false);
        promptEl.focus();
      } else if (msg.type === 'done') {
        currentAssistantEl = null;
        setBusy(false);
        promptEl.focus();
      } else if (msg.type === 'error' && typeof msg.error === 'string') {
        if (currentAssistantEl && !currentAssistantEl.textContent) {
          currentAssistantEl.remove();
        }
        appendBubble('error', '오류: ' + msg.error);
        currentAssistantEl = null;
        setBusy(false);
        promptEl.focus();
      }
    });
  </script>
</body>
</html>`;
  }
}