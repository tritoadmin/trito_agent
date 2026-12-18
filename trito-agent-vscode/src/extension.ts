import * as vscode from 'vscode';
import { AgentViewProvider } from './agentViewProvider';

export function activate(context: vscode.ExtensionContext) {
  const provider = new AgentViewProvider(context.extensionUri);

  context.subscriptions.push(
    vscode.window.registerWebviewViewProvider(AgentViewProvider.viewType, provider, {
      webviewOptions: {
        retainContextWhenHidden: true
      }
    })
  );
}

export function deactivate() {}