import '@fontsource-variable/inter';
import './styles.css';
import { render } from 'preact';
import { App } from './ui/App';
import { applyTheme } from './ui/theme';
import { onPrefs, prefs } from './ui/prefs';
import { requestPersistence } from './store/db';
import { sync } from './sync/engine';
import { markFirstUse } from './ui/support';

let night = prefs().night;
applyTheme(night);
onPrefs((p) => { if (p.night !== night) { night = p.night; applyTheme(night); } });

markFirstUse();
render(<App />, document.getElementById('app')!);

// Storage that the browser should not evict (Safari clears script-written storage after 7 idle days without it).
void requestPersistence();
void sync.start();

if ('serviceWorker' in navigator && import.meta.env.PROD) {
  addEventListener('load', () => { navigator.serviceWorker.register('/sw.js').catch(() => {}); });
}
