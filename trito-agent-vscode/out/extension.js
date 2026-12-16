"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.activate = activate;
exports.deactivate = deactivate;
const vscode = require("vscode");
const agentViewProvider_1 = require("./agentViewProvider");
function activate(context) {
    const provider = new agentViewProvider_1.AgentViewProvider(context.extensionUri);
    context.subscriptions.push(vscode.window.registerWebviewViewProvider(agentViewProvider_1.AgentViewProvider.viewType, provider, {
        webviewOptions: {
            retainContextWhenHidden: true
        }
    }));
}
function deactivate() { }
//# sourceMappingURL=extension.js.map