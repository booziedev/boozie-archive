import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';

import { App } from './App';
import { AuthProvider } from './context/AuthContext';
import { FavoritesProvider } from './context/FavoritesContext';
import { ThemeProvider } from './context/ThemeContext';
import { PlayerProvider } from './context/PlayerContext';
import { PresenceProvider } from './context/PresenceContext';
import { DevicesProvider } from './context/DevicesContext';
import './index.css';

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      // The library only changes when the Pi rescans, so be generous.
      staleTime: 5 * 60 * 1000,
      gcTime: 30 * 60 * 1000,
      retry: 1,
      refetchOnWindowFocus: false,
    },
  },
});

/**
 * Holds the page at 1x on touch devices.
 *
 * The viewport meta covers Android and the installed iOS PWA, but Safari on
 * iOS has ignored `user-scalable=no` in a normal tab since iOS 10, so a pinch
 * while scrolling a list would zoom the app and leave it panned off-centre.
 * Safari fires its own non-standard `gesture*` events for a pinch — cancelling
 * those stops the zoom without touching ordinary scrolling. `touch-action` in
 * the stylesheet handles the double-tap case.
 */
for (const type of ['gesturestart', 'gesturechange', 'gestureend']) {
  document.addEventListener(type, (event) => event.preventDefault(), { passive: false });
}

const container = document.getElementById('root');
if (!container) throw new Error('Root element not found');

createRoot(container).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        {/* Auth wraps the rest: the player and favourites belong to a session. */}
        <ThemeProvider>
          <AuthProvider>
            <FavoritesProvider>
              <PlayerProvider>
                {/* Presence reads the player and the session, so it sits inside both. */}
                <PresenceProvider>
                  {/* Inside presence: while this device remote-controls another,
                      presence must still describe this device's own playback. */}
                  <DevicesProvider>
                    <App />
                  </DevicesProvider>
                </PresenceProvider>
              </PlayerProvider>
            </FavoritesProvider>
          </AuthProvider>
        </ThemeProvider>
      </BrowserRouter>
    </QueryClientProvider>
  </StrictMode>,
);

/**
 * The service worker only runs in production builds: in dev it would serve a
 * stale bundle and hide code changes.
 */
if (import.meta.env.PROD && 'serviceWorker' in navigator) {
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/sw.js').catch((error) => {
      console.warn('Service worker registration failed', error);
    });
  });
}
