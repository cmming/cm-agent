const { contextBridge, ipcRenderer } = require('electron');

// 仅在内置启动加载页（splash.html）中暴露受限状态与操作接口，不向业务 Web 控制台注入任何 Node 能力。
contextBridge.exposeInMainWorld('cmAgentSplash', {
  onState: (listener) => {
    if (typeof listener !== 'function') return;
    ipcRenderer.on('splash-state', (_event, payload) => listener(payload));
  },
  retry: () => ipcRenderer.send('splash-action', 'retry'),
  openDataDir: () => ipcRenderer.send('splash-action', 'open-data-dir'),
  quit: () => ipcRenderer.send('splash-action', 'quit')
});
