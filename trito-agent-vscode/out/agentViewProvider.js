"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.AgentViewProvider = void 0;
const vscode = require("vscode");
const crypto = require("crypto");
class AgentViewProvider {
    extensionUri;
    static viewType = 'tritoAgent.chatView';
    view;
    conversationId;
    constructor(extensionUri) {
        this.extensionUri = extensionUri;
        this.conversationId = `vscode-${crypto.randomUUID().slice(0, 8)}`;
    }
    resolveWebviewView(webviewView) {
        this.view = webviewView;
        webviewView.webview.options = {
            enableScripts: true,
            localResourceRoots: [this.extensionUri]
        };
        webviewView.webview.html = this.getHtml(webviewView.webview);
        webviewView.webview.onDidReceiveMessage(async (msg) => {
            if (msg?.type === 'sendMessage') {
                const text = String(msg.text ?? '').trim();
                if (!text)
                    return;
                await this.handleStreamRequest(text);
            }
        });
    }
    async handleStreamRequest(message) {
        const config = vscode.workspace.getConfiguration('tritoAgent');
        const baseUrl = config.get('baseUrl', 'http://localhost:9090').replace(/\/+$/, '');
        const url = new URL('/api/agent/stream', baseUrl);
        url.searchParams.set('conversationId', this.conversationId);
        url.searchParams.set('message', message);
        try {
            const response = await fetch(url.toString(), {
                method: 'GET',
                headers: { Accept: 'text/event-stream' }
            });
            if (!response.ok || !response.body) {
                this.postToWebview({
                    type: 'error',
                    error: `HTTP ${response.status} ${response.statusText}`
                });
                return;
            }
            const reader = response.body.getReader();
            const decoder = new TextDecoder('utf-8');
            let buffer = '';
            while (true) {
                const { value, done } = await reader.read();
                if (done)
                    break;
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
            if (buffer.trim().length > 0) {
                this.postToWebview({ type: 'chunk', text: buffer.trim() });
            }
            this.postToWebview({ type: 'done' });
        }
        catch (err) {
            const errMsg = err instanceof Error ? err.message : String(err);
            this.postToWebview({ type: 'error', error: errMsg });
        }
    }
    postToWebview(payload) {
        this.view?.webview.postMessage(payload);
    }
    getHtml(webview) {
        const nonce = crypto.randomBytes(16).toString('base64url');
        const cspSource = webview.cspSource;
        return `<!DOCTYPE html>
<html lang="ko">
<head>
  <meta charset="UTF-8" />
  <meta http-equiv="Content-Security-Policy"
        content="default-src 'none'; style-src ${cspSource} 'unsafe-inline'; script-src 'nonce-${nonce}';" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Trito Agent</title>
  <style>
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
    <textarea id="prompt" placeholder="질문을 입력하세요 (Enter 전송, Shift+Enter 줄바꿈)"></textarea>
    <button id="sendBtn" type="submit">전송</button>
  </form>

  <script nonce="${nonce}">
    const vscode = acquireVsCodeApi();
    const messagesEl = document.getElementById('messages');
    const formEl = document.getElementById('input-area');
    const promptEl = document.getElementById('prompt');
    const sendBtn = document.getElementById('sendBtn');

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

    promptEl.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
        e.preventDefault();
        formEl.requestSubmit();
      }
    });

    window.addEventListener('message', (event) => {
      const msg = event.data;
      if (msg.type === 'chunk' && currentAssistantEl) {
        currentAssistantEl.textContent += msg.text;
        messagesEl.scrollTop = messagesEl.scrollHeight;
      } else if (msg.type === 'done') {
        currentAssistantEl = null;
        setBusy(false);
        promptEl.focus();
      } else if (msg.type === 'error') {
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
exports.AgentViewProvider = AgentViewProvider;
//# sourceMappingURL=agentViewProvider.js.map