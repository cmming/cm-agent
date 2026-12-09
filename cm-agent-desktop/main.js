const { app, BrowserWindow, Menu, Tray, ipcMain, shell, dialog, nativeImage } = require('electron');
const { spawn } = require('child_process');
const path = require('path');
const fs = require('fs');
const readline = require('readline');

const EVENT_PREFIX = 'CM_AGENT_SHELL_EVENT ';
const DEFAULT_DATA_DIR = path.join(process.env.LOCALAPPDATA || app.getPath('appData'), 'CM Agent Desktop Data');

let mainWindow = null;
let tray = null;
let backendProcess = null;
let backendOrigin = null;
let backendDataDir = DEFAULT_DATA_DIR;
let isQuitting = false;
let shutdownPromise = null;
let appIcon = null;

// 强制单实例：重复双击图标直接唤起已有主窗口，避免重复启动内嵌数据库。
if (!app.requestSingleInstanceLock()) {
  app.quit();
  process.exit(0);
}

app.on('second-instance', () => {
  showMainWindow();
});

function resolveAppIcon() {
  if (appIcon) return appIcon;
  const pngPath = path.join(__dirname, 'assets', 'icon.png');
  if (fs.existsSync(pngPath)) {
    appIcon = nativeImage.createFromPath(pngPath);
    return appIcon;
  }
  return undefined;
}

function resolveBackendLayout() {
  const candidates = [];
  if (process.env.CM_AGENT_DESKTOP_BACKEND_DIR) {
    candidates.push(path.resolve(process.env.CM_AGENT_DESKTOP_BACKEND_DIR));
  }
  candidates.push(path.join(process.resourcesPath, 'backend'));
  candidates.push(path.join(__dirname, 'backend'));

  for (const dir of candidates) {
    const javaExe = path.join(dir, 'runtime', 'bin', 'java.exe');
    const serverJar = path.join(dir, 'cm-agent-server.jar');
    const postgresDir = path.join(dir, 'postgres');
    if (fs.existsSync(javaExe) && fs.existsSync(serverJar)) {
      return {
        backendDir: dir,
        javaExe,
        serverJar,
        postgresDir: fs.existsSync(postgresDir) ? postgresDir : null
      };
    }
  }
  return null;
}

function showMainWindow() {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  if (mainWindow.isMinimized()) {
    mainWindow.restore();
  }
  mainWindow.show();
  mainWindow.focus();
}

function sendSplashState(payload) {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  const url = mainWindow.webContents.getURL();
  if (url.startsWith('file://')) {
    mainWindow.webContents.send('splash-state', payload);
  }
}

function isSameBackendOrigin(targetUrl) {
  if (!backendOrigin || !targetUrl) return false;
  try {
    return new URL(targetUrl).origin === new URL(backendOrigin).origin;
  } catch {
    return false;
  }
}

function navigateToConsolePath(consolePath) {
  if (!mainWindow || mainWindow.isDestroyed() || !backendOrigin) return;
  const target = new URL(consolePath, backendOrigin).toString();
  showMainWindow();
  mainWindow.loadURL(target);
}

function sendBackendCommand(line) {
  if (backendProcess && backendProcess.stdin && !backendProcess.stdin.destroyed) {
    try {
      backendProcess.stdin.write(line + '\n');
      return true;
    } catch {
      return false;
    }
  }
  return false;
}

function buildApplicationMenu() {
  const template = [
    {
      label: '工作台',
      submenu: [
        { label: '聊天（V3）', accelerator: 'CmdOrCtrl+1', click: () => navigateToConsolePath('/console/v3/chat.html') },
        { label: '控制台概览（V3）', accelerator: 'CmdOrCtrl+2', click: () => navigateToConsolePath('/console/v3/overview.html') },
        { label: '项目聊天（V2）', accelerator: 'CmdOrCtrl+3', click: () => navigateToConsolePath('/console/v2/chat.html') },
        { type: 'separator' },
        { label: '模型配置', click: () => navigateToConsolePath('/console/v3/model-configs.html') },
        { label: 'Agent 管理', click: () => navigateToConsolePath('/console/v3/agents.html') },
        { label: '技能管理', click: () => navigateToConsolePath('/console/v3/skills.html') },
        { label: '工具管理', click: () => navigateToConsolePath('/console/v3/tools.html') },
        { label: '系统设置', accelerator: 'CmdOrCtrl+,', click: () => navigateToConsolePath('/console/v3/settings.html') },
        { type: 'separator' },
        { label: '隐藏到系统托盘', click: () => mainWindow && mainWindow.hide() },
        { label: '退出 CM Agent', accelerator: 'Alt+F4', click: () => quitApplication() }
      ]
    },
    {
      label: '视图',
      submenu: [
        { label: '后退', accelerator: 'Alt+Left', click: () => mainWindow && mainWindow.webContents.navigationHistory.canGoBack() && mainWindow.webContents.navigationHistory.goBack() },
        { label: '前进', accelerator: 'Alt+Right', click: () => mainWindow && mainWindow.webContents.navigationHistory.canGoForward() && mainWindow.webContents.navigationHistory.goForward() },
        { label: '刷新页面', accelerator: 'CmdOrCtrl+R', click: () => mainWindow && mainWindow.webContents.reload() },
        { type: 'separator' },
        { role: 'resetZoom', label: '重置缩放' },
        { role: 'zoomIn', label: '放大' },
        { role: 'zoomOut', label: '缩小' },
        { type: 'separator' },
        { label: '开发者工具', accelerator: 'F12', click: () => mainWindow && mainWindow.webContents.toggleDevTools() }
      ]
    },
    {
      label: '应用',
      submenu: [
        { label: '复制管理员密码（admin）', click: () => sendBackendCommand('COPY_ADMIN_PASSWORD') },
        { label: '重新免密登录', click: () => sendBackendCommand('ISSUE_LOGIN_URL /console/v3/chat.html') },
        { label: '打开数据目录', click: () => openDataDirectory() }
      ]
    }
  ];
  Menu.setApplicationMenu(Menu.buildFromTemplate(template));
}

function setupTray() {
  const icon = resolveAppIcon();
  if (!icon) return;
  tray = new Tray(icon);
  tray.setToolTip('CM Agent 桌面版（离线单机）');
  const contextMenu = Menu.buildFromTemplate([
    { label: '打开主窗口', click: () => showMainWindow() },
    { label: '聊天（V3）', click: () => navigateToConsolePath('/console/v3/chat.html') },
    { label: '项目聊天（V2）', click: () => navigateToConsolePath('/console/v2/chat.html') },
    { label: '系统设置', click: () => navigateToConsolePath('/console/v3/settings.html') },
    { type: 'separator' },
    { label: '复制管理员密码', click: () => sendBackendCommand('COPY_ADMIN_PASSWORD') },
    { label: '打开数据目录', click: () => openDataDirectory() },
    { type: 'separator' },
    { label: '退出 CM Agent', click: () => quitApplication() }
  ]);
  tray.setContextMenu(contextMenu);
  tray.on('click', () => showMainWindow());
}

function openDataDirectory() {
  const target = backendDataDir || DEFAULT_DATA_DIR;
  if (fs.existsSync(target)) {
    shell.openPath(target);
  } else {
    shell.openPath(path.dirname(target));
  }
}

function createMainWindow() {
  mainWindow = new BrowserWindow({
    width: 1360,
    height: 860,
    minWidth: 960,
    minHeight: 640,
    title: 'CM Agent',
    backgroundColor: '#0b1120',
    icon: resolveAppIcon(),
    show: false,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true
    }
  });

  mainWindow.once('ready-to-show', () => {
    mainWindow.show();
  });

  // 外部链接交由系统默认浏览器打开，防止第三方页面劫持桌面应用窗口。
  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    if (isSameBackendOrigin(url)) {
      return { action: 'allow' };
    }
    if (/^https?:\/\//i.test(url)) {
      shell.openExternal(url);
    }
    return { action: 'deny' };
  });

  mainWindow.webContents.on('will-navigate', (event, url) => {
    if (url.startsWith('file://') || isSameBackendOrigin(url)) {
      return;
    }
    if (/^https?:\/\//i.test(url)) {
      event.preventDefault();
      shell.openExternal(url);
    }
  });

  mainWindow.on('close', (event) => {
    if (isQuitting) {
      return;
    }
    event.preventDefault();
    quitApplication();
  });

  mainWindow.loadFile(path.join(__dirname, 'splash.html'));
}

function startBackend() {
  const layout = resolveBackendLayout();
  if (!layout) {
    sendSplashState({
      type: 'ERROR',
      errorCode: 'DESKTOP_BACKEND_MISSING',
      message: '未找到随包内置的 Java 21 运行时或服务端程序（resources/backend），请重新下载完整桌面包。'
    });
    return;
  }

  backendOrigin = null;
  sendSplashState({ type: 'STAGE', stage: 'INIT', message: '正在准备本机私有数据目录与凭据…' });

  const env = { ...process.env };
  if (layout.postgresDir && !env.CM_AGENT_PILOT_POSTGRES_DIR) {
    env.CM_AGENT_PILOT_POSTGRES_DIR = layout.postgresDir;
  }
  // 屏蔽旧的浏览器自动拉起行为，由 Electron 主窗口承接界面呈现。
  env.CM_AGENT_PILOT_NO_BROWSER = '1';

  const child = spawn(
    layout.javaExe,
    ['-Dcm-agent.desktop.shell=true', '-Dfile.encoding=UTF-8', '-jar', layout.serverJar],
    {
      cwd: layout.backendDir,
      env,
      windowsHide: true,
      stdio: ['pipe', 'pipe', 'pipe']
    }
  );
  backendProcess = child;

  let receivedTerminalEvent = false;
  const stdoutReader = readline.createInterface({ input: child.stdout });
  stdoutReader.on('line', (line) => {
    if (!line.startsWith(EVENT_PREFIX)) {
      return;
    }
    let event;
    try {
      event = JSON.parse(line.slice(EVENT_PREFIX.length));
    } catch {
      return;
    }
    handleBackendEvent(event);
    if (event.type === 'ERROR' || event.type === 'STOPPED') {
      receivedTerminalEvent = true;
    }
  });

  child.on('error', () => {
    if (isQuitting) return;
    sendSplashState({
      type: 'ERROR',
      errorCode: 'DESKTOP_JAVA_SPAWN_FAILED',
      message: '无法拉起内置 Java 21 后端进程，请检查安装包是否完整或被安全软件拦截。'
    });
  });

  child.on('exit', (code) => {
    if (backendProcess === child) {
      backendProcess = null;
    }
    if (!isQuitting && !receivedTerminalEvent) {
      sendSplashState({
        type: 'ERROR',
        errorCode: 'DESKTOP_BACKEND_EXITED',
        message: `本机后端服务意外退出（退出码 ${code ?? '未知'}），请打开数据目录查看 launcher.log 与 postgres.log。`
      });
    }
  });
}

function handleBackendEvent(event) {
  switch (event.type) {
    case 'STAGE':
      sendSplashState(event);
      break;
    case 'READY':
      backendOrigin = event.origin;
      if (event.dataDir) {
        backendDataDir = event.dataDir;
      }
      sendSplashState({ type: 'STAGE', stage: 'READY', message: '服务已就绪，正在进入工作台…' });
      if (mainWindow && !mainWindow.isDestroyed()) {
        mainWindow.loadURL(event.loginUrl || event.fallbackUrl);
      }
      break;
    case 'LOGIN_URL':
      if (mainWindow && !mainWindow.isDestroyed() && event.loginUrl) {
        showMainWindow();
        mainWindow.loadURL(event.loginUrl);
      }
      break;
    case 'PASSWORD_COPIED':
      if (mainWindow && !mainWindow.isDestroyed()) {
        dialog.showMessageBox(mainWindow, {
          type: 'info',
          title: 'CM Agent',
          message: `已将账号 ${event.username || 'admin'} 的登录密码复制到剪贴板。`,
          buttons: ['确定']
        });
      }
      break;
    case 'ERROR':
      if (mainWindow && !mainWindow.isDestroyed()) {
        if (!mainWindow.webContents.getURL().startsWith('file://')) {
          mainWindow.loadFile(path.join(__dirname, 'splash.html')).then(() => sendSplashState(event));
        } else {
          sendSplashState(event);
        }
      }
      break;
    case 'STOPPING':
      sendSplashState({ type: 'STAGE', stage: 'STOPPING', message: event.message });
      break;
    default:
      break;
  }
}

function stopBackendGracefully() {
  if (shutdownPromise) return shutdownPromise;
  const child = backendProcess;
  if (!child || child.exitCode !== null) {
    return Promise.resolve();
  }
  shutdownPromise = new Promise((resolve) => {
    let settled = false;
    const finish = () => {
      if (settled) return;
      settled = true;
      resolve();
    };

    const forceTimer = setTimeout(() => {
      if (child.exitCode === null) {
        try {
          spawn('taskkill.exe', ['/PID', String(child.pid), '/T', '/F'], { windowsHide: true });
        } catch {
          child.kill('SIGKILL');
        }
      }
      finish();
    }, 25000);

    child.once('exit', () => {
      clearTimeout(forceTimer);
      finish();
    });

    // 通过 stdin 发送 SHUTDOWN 并关闭管道，后端将依次优雅关闭 Spring 与 PostgreSQL 16。
    sendBackendCommand('SHUTDOWN');
    try {
      child.stdin && !child.stdin.destroyed && child.stdin.end();
    } catch {
      // 管道已关闭时忽略。
    }
  });
  return shutdownPromise;
}

async function quitApplication() {
  if (isQuitting) return;
  isQuitting = true;
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.hide();
  }
  await stopBackendGracefully();
  if (tray) {
    tray.destroy();
    tray = null;
  }
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.destroy();
  }
  app.quit();
}

ipcMain.on('splash-action', async (_event, action) => {
  if (action === 'retry') {
    await stopBackendGracefully();
    shutdownPromise = null;
    startBackend();
  } else if (action === 'open-data-dir') {
    openDataDirectory();
  } else if (action === 'quit') {
    quitApplication();
  }
});

app.whenReady().then(() => {
  buildApplicationMenu();
  createMainWindow();
  setupTray();
  mainWindow.webContents.once('did-finish-load', () => {
    startBackend();
  });
});

app.on('before-quit', (event) => {
  if (!isQuitting && backendProcess && backendProcess.exitCode === null) {
    event.preventDefault();
    quitApplication();
  }
});

app.on('window-all-closed', () => {
  if (!isQuitting) {
    quitApplication();
  }
});
