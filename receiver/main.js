const {app, BrowserWindow, Notification, powerSaveBlocker, session} = require('electron');
const RECEIVER_URL = 'https://phone-screen-share.quij2645.workers.dev/';
let win;
function createWindow() {
  win = new BrowserWindow({width: 1280, height: 800, fullscreen: false, autoHideMenuBar: true, backgroundColor: '#05070d', webPreferences: {contextIsolation: true, nodeIntegration: false}});
  win.loadURL(RECEIVER_URL);
  win.webContents.setWindowOpenHandler(() => ({action: 'deny'}));
  win.on('closed', () => { win = null; });
}
app.whenReady().then(() => {
  app.setAppUserModelId('com.screenshare.receiver');
  session.defaultSession.setPermissionRequestHandler((webContents, permission, callback) => {
    callback(['notifications', 'media', 'display-capture', 'fullscreen'].includes(permission));
  });
  powerSaveBlocker.start('prevent-display-sleep');
  if (Notification.isSupported()) {
    new Notification({title: 'Screen Share receiver ready', body: 'This PC is registered as a casting device. Allow notifications and private-network firewall.'}).show();
  }
  createWindow();
  app.on('activate', () => { if (BrowserWindow.getAllWindows().length === 0) createWindow(); });
});
app.on('window-all-closed', () => { if (process.platform !== 'darwin') app.quit(); });
