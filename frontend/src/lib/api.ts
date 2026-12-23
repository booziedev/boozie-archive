import { apiUrl } from './config';
import { getDeviceId } from './deviceId';
import type {
  AccountUser,
  AdminAccountUser,
  Album,
  Attachment,
  AlbumDetail,
  Device,
  DeviceCommand,
  DeviceCommandName,
  DeviceKind,
  DeviceState,
  Artist,
  ArtistDetail,
  AuthContextInfo,
  EmojiResult,
  FriendStatus,
  FriendSummary,
  GifResult,
  Invite,
  LibraryStats,
  LiveListener,
  TimedOutUser,
  HistoryRange,
  LinerNotes,
  Lyrics,
  Message,
  NowPlaying,
  Page,
  PartyState,
  PlaybackHold,
  PendingProfile,
  PlayRecord,
  Layout,
  NavidromeImportResult,
  QualityOption,
  NavidromePlaylist,
  Playlist,
  PlaylistEntry,
  PlaylistMember,
  PlaylistRole,
  PlaylistVisibility,
  PrivacySettings,
  PublicProfile,
  Recap,
  SearchResults,
  SiteSettings,
  SortKey,
  Station,
  StationProbe,
  DirectoryStation,
  StickerProviders,
  Suggestion,
  ThreadSummary,
  TopEntry,
  Track,
  CandidateResults,
  ExternalPlay,
  Favourites,
  FavouriteKind,
  ExternalSummary,
  FeaturedKind,
  Showcase,
  SlotCount,
  ScrobbleConnection,
} from './types';

/** Thrown for any non-2xx response so the UI can show a real message. */
export class ApiError extends Error {
  constructor(
    message: string,
    readonly status: number,
    /** Machine-readable reason, e.g. `invite_expired` or `unauthenticated`. */
    readonly code?: string,
  ) {
    super(message);
    this.name = 'ApiError';
  }

  get isUnauthenticated(): boolean {
    return this.status === 401;
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  let response: Response;
  try {
    response = await fetch(apiUrl(path), {
      ...init,
      // The session lives in an httpOnly cookie, so every call must send
      // credentials — including cross-origin ones when the frontend is hosted
      // separately from the Pi.
      credentials: 'include',
      headers: { Accept: 'application/json', ...(init?.headers ?? {}) },
    });
  } catch {
    throw new ApiError(
      'Could not reach the archive server. Check that the backend is running and that the API URL is correct.',
      0,
    );
  }

  if (!response.ok) {
    let message = `Request failed (${response.status})`;
    let code: string | undefined;
    try {
      const body = (await response.json()) as { error?: string; code?: string };
      if (body?.error) message = body.error;
      code = body?.code;
    } catch {
      // Non-JSON error body — keep the generic message.
    }
    throw new ApiError(message, response.status, code);
  }

  return (await response.json()) as T;
}

export interface ListParams {
  q?: string;
  genre?: string;
  year?: number;
  bpmMin?: number;
  bpmMax?: number;
  key?: string;
  /** Albums only: lossless | hires | cd | lossy | "<bits>-<hz>". */
  quality?: string;
  sort?: SortKey;
  limit?: number;
  offset?: number;
  artistId?: string;
  albumId?: string;
}

function qs(params: ListParams = {}): string {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value === undefined || value === null || value === '') continue;
    search.set(key, String(value));
  }
  const serialized = search.toString();
  return serialized ? `?${serialized}` : '';
}

function jsonRequest<T>(path: string, method: string, body?: unknown): Promise<T> {
  const headers: Record<string, string> = {
    // Marks the call as coming from our own client. The server requires either
    // a matching Origin or this header on cookie-authenticated writes, which is
    // what stops a third-party page acting as the user.
    'X-Requested-With': 'boozie-archive',
  };

  /**
   * Only declare a JSON body when there is one.
   *
   * Fastify rejects `Content-Type: application/json` with an empty body as a
   * 400, which silently broke every POST that takes no arguments — logout
   * above all: the request failed, the session stayed alive on the server, and
   * the client cleared its own state anyway, so it only *looked* signed out
   * until the next page load restored it.
   */
  if (body !== undefined) headers['Content-Type'] = 'application/json';

  return request<T>(path, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  });
}

export const auth = {
  context: () => request<AuthContextInfo>('/api/auth/context'),
  me: () => request<{ user: AccountUser | null }>('/api/auth/me'),
  login: (username: string, password: string) =>
    jsonRequest<{ user: AccountUser }>('/api/auth/login', 'POST', { username, password }),
  register: (input: { username: string; password: string; inviteCode?: string }) =>
    jsonRequest<{ user: AccountUser }>('/api/auth/register', 'POST', input),
  logout: () => jsonRequest<{ ok: true }>('/api/auth/logout', 'POST'),
  checkInvite: (code: string) =>
    request<{ valid: boolean; reason?: string }>(`/api/auth/invite/${encodeURIComponent(code)}`),
  changePassword: (currentPassword: string, newPassword: string) =>
    jsonRequest<{ ok: true }>('/api/auth/password', 'POST', { currentPassword, newPassword }),
};

export const suggestions = {
  mine: () =>
    request<{ suggestions: Suggestion[]; accepts: string[]; maxBytes: number }>(
      '/api/suggestions/mine',
    ),
  create: (body: string) =>
    jsonRequest<{ suggestion: Suggestion }>('/api/suggestions', 'POST', { body }),
  upload: (file: File, note: string) => {
    const form = new FormData();
    // The note goes first so the server has it by the time the file arrives.
    form.append('note', note);
    form.append('file', file);
    return request<{ suggestion: Suggestion }>('/api/suggestions/upload', {
      method: 'POST',
      headers: { 'X-Requested-With': 'boozie-archive' },
      body: form,
    });
  },
};

export const admin = {
  settings: () =>
    request<{ settings: SiteSettings; pendingSuggestions: number }>('/api/admin/settings'),
  setMaintenance: (enabled: boolean, message?: string) =>
    jsonRequest<{ settings: SiteSettings }>('/api/admin/settings/maintenance', 'PUT', {
      enabled,
      message,
    }),
  setAnnouncement: (enabled: boolean, message: string) =>
    jsonRequest<{ settings: SiteSettings }>('/api/admin/settings/announcement', 'PUT', {
      enabled,
      message,
    }),

  suggestions: (status?: string) =>
    request<{ suggestions: Suggestion[] }>(
      `/api/admin/suggestions${status ? `?status=${encodeURIComponent(status)}` : ''}`,
    ),
  /** Streams a quarantined upload so it can be listened to before deciding. */
  suggestionFileUrl: (id: string) => apiUrl(`/api/admin/suggestions/${encodeURIComponent(id)}/file`),
  acceptSuggestion: (id: string, note?: string) =>
    jsonRequest<{ suggestion: Suggestion }>(
      `/api/admin/suggestions/${encodeURIComponent(id)}/accept`,
      'POST',
      { note },
    ),
  denySuggestion: (id: string, note?: string) =>
    jsonRequest<{ suggestion: Suggestion }>(
      `/api/admin/suggestions/${encodeURIComponent(id)}/deny`,
      'POST',
      { note },
    ),

  invites: () => request<{ invites: Invite[] }>('/api/admin/invites'),
  createInvite: (input: { label?: string; expiresInSeconds: number | null; maxUses: number | null }) =>
    jsonRequest<{ invite: Invite }>('/api/admin/invites', 'POST', input),
  setInviteDisabled: (id: string, disabled: boolean) =>
    jsonRequest<{ invite: Invite }>(`/api/admin/invites/${encodeURIComponent(id)}`, 'PATCH', { disabled }),
  deleteInvite: (id: string) =>
    jsonRequest<{ ok: true }>(`/api/admin/invites/${encodeURIComponent(id)}`, 'DELETE'),

  users: () => request<{ users: AdminAccountUser[] }>('/api/admin/users'),

  /**
   * Who is playing what right now, and who is currently timed out.
   *
   * `serverTime` is the Pi's clock when the rows were read. The panel derives
   * a live position from it rather than trusting the browser's, which would
   * offset every bar by however far the two machines disagree.
   */
  live: () =>
    request<{ listeners: LiveListener[]; serverTime: string; timedOut: TimedOutUser[] }>(
      '/api/admin/live',
    ),
  /** Holds their playback for a while — enforced at the stream route too. */
  holdUser: (id: string, minutes: number, reason?: string) =>
    jsonRequest<{ holdUntil: string; holdReason: string | null }>(
      `/api/admin/users/${encodeURIComponent(id)}/hold`,
      'POST',
      { minutes, reason },
    ),
  releaseUser: (id: string) =>
    jsonRequest<{ ok: true }>(`/api/admin/users/${encodeURIComponent(id)}/hold`, 'DELETE'),
  commandUser: (id: string, command: 'skip' | 'stop') =>
    jsonRequest<{ ok: true }>(`/api/admin/users/${encodeURIComponent(id)}/command`, 'POST', {
      command,
    }),
  noticeUser: (id: string, text: string) =>
    jsonRequest<{ ok: true }>(`/api/admin/users/${encodeURIComponent(id)}/notice`, 'POST', { text }),
  signOutUser: (id: string) =>
    jsonRequest<{ ok: true; sessions: number }>(
      `/api/admin/users/${encodeURIComponent(id)}/signout`,
      'POST',
    ),
  timeoutUser: (id: string, minutes: number) =>
    jsonRequest<{ timeoutUntil: string }>(
      `/api/admin/users/${encodeURIComponent(id)}/timeout`,
      'POST',
      { minutes },
    ),
  clearTimeout: (id: string) =>
    jsonRequest<{ ok: true }>(`/api/admin/users/${encodeURIComponent(id)}/timeout`, 'DELETE'),
  updateUser: (id: string, patch: { role?: 'user' | 'admin'; disabled?: boolean }) =>
    jsonRequest<{ user: AccountUser }>(`/api/admin/users/${encodeURIComponent(id)}`, 'PATCH', patch),
  deleteUser: (id: string) =>
    jsonRequest<{ ok: true }>(`/api/admin/users/${encodeURIComponent(id)}`, 'DELETE'),
};

export const social = {
  // profiles
  // Both profile reads carry the showcase, since the page always wants both.
  myProfile: () => request<{ profile: PublicProfile; showcase: Showcase }>('/api/profile/me'),
  updateProfile: (patch: {
    displayName?: string | null;
    bio?: string | null;
    avatarUrl?: string | null;
    accentColor?: string | null;
  }) => jsonRequest<{ profile: PublicProfile }>('/api/profile/me', 'PATCH', patch),
  profile: (username: string) =>
    request<{ profile: PublicProfile; showcase: Showcase }>(
      `/api/profile/${encodeURIComponent(username)}`,
    ),

  /**
   * Uploads a profile picture. The body is multipart, so no JSON content type
   * here — the browser sets its own boundary — but the CSRF marker still goes
   * along, since this is a cookie-authenticated write.
   */
  uploadAvatar: (file: File) => {
    const form = new FormData();
    form.append('file', file);
    return request<{ profile: PublicProfile }>('/api/profile/me/avatar', {
      method: 'POST',
      headers: { 'X-Requested-With': 'boozie-archive' },
      body: form,
    });
  },
  removeAvatar: () => jsonRequest<{ profile: PublicProfile }>('/api/profile/me/avatar', 'DELETE'),
  searchUsers: (q: string) =>
    request<{ users: PublicProfile[] }>(`/api/users/search?q=${encodeURIComponent(q)}`),

  // friends
  friends: () =>
    request<{ friends: FriendSummary[]; incoming: PendingProfile[]; outgoing: PendingProfile[] }>(
      '/api/friends',
    ),
  addFriend: (userId: string) =>
    jsonRequest<{ status: FriendStatus }>('/api/friends/requests', 'POST', { userId }),
  acceptFriend: (friendshipId: string) =>
    jsonRequest<{ status: FriendStatus }>(
      `/api/friends/requests/${encodeURIComponent(friendshipId)}/accept`,
      'POST',
    ),
  removeFriend: (userId: string) =>
    jsonRequest<{ status: FriendStatus }>(`/api/friends/${encodeURIComponent(userId)}`, 'DELETE'),
  blockUser: (userId: string) =>
    jsonRequest<{ status: FriendStatus }>(`/api/friends/${encodeURIComponent(userId)}/block`, 'POST'),
  unblockUser: (userId: string) =>
    jsonRequest<{ status: FriendStatus }>(`/api/friends/${encodeURIComponent(userId)}/block`, 'DELETE'),

  // direct messages
  threads: () => request<{ threads: ThreadSummary[] }>('/api/dm/threads'),
  openThread: (userId: string) =>
    jsonRequest<{ threadId: string }>('/api/dm/threads', 'POST', { userId }),
  messages: (threadId: string, before?: string) =>
    request<{ messages: Message[] }>(
      `/api/dm/threads/${encodeURIComponent(threadId)}/messages${before ? `?before=${encodeURIComponent(before)}` : ''}`,
    ),
  sendMessage: (threadId: string, input: { body?: string; attachment?: Attachment }) =>
    jsonRequest<{ message: Message }>(
      `/api/dm/threads/${encodeURIComponent(threadId)}/messages`,
      'POST',
      input,
    ),
  markRead: (threadId: string) =>
    jsonRequest<{ ok: true }>(`/api/dm/threads/${encodeURIComponent(threadId)}/read`, 'POST'),
  deleteMessage: (messageId: string) =>
    jsonRequest<{ ok: true }>(`/api/dm/messages/${encodeURIComponent(messageId)}`, 'DELETE'),

  badges: () => request<{ messages: number; friendRequests: number }>('/api/social/badges'),
};

/** Listening status, its privacy controls, and listen-along sessions. */
export const presence = {
  /**
   * Reports the player's state. `now` is null when nothing is loaded, which
   * retracts the status rather than letting it linger until it expires.
   */
  heartbeat: (now: NowPlayingInput | null) =>
    jsonRequest<{ now: NowPlaying | null; party: PartyState | null }>('/api/presence', 'PUT', {
      now,
      // Which of the member's devices this is, so an idle one can't overwrite a playing one.
      deviceId: getDeviceId(),
    }),
  /**
   * Everything that changes while the app is open, in one request: every status
   * the viewer may see, and the session they are in.
   */
  live: () =>
    request<{
      statuses: Record<string, NowPlaying>;
      party: PartyState | null;
      /** Set while an admin is holding this player, with its end time. */
      hold: PlaybackHold | null;
      /** A one-shot instruction, with the stamp the client dedupes on. */
      command: 'skip' | 'stop' | null;
      commandAt: string | null;
      notice: string | null;
      noticeAt: string | null;
    }>('/api/presence/live'),

  privacy: () => request<PrivacySettings>('/api/presence/privacy'),
  setPrivacy: (patch: Partial<PrivacySettings>) =>
    jsonRequest<PrivacySettings>('/api/presence/privacy', 'PATCH', patch),

  currentParty: () => request<{ party: PartyState | null }>('/api/parties/current'),
  /** Starts listening along with someone, from their profile. */
  listenAlongWith: (userId: string) =>
    jsonRequest<{ party: PartyState }>('/api/parties/listen-along', 'POST', { userId }),
  party: (id: string) => request<{ party: PartyState }>(`/api/parties/${encodeURIComponent(id)}`),
  joinParty: (id: string) =>
    jsonRequest<{ party: PartyState }>(`/api/parties/${encodeURIComponent(id)}/join`, 'POST'),
  leaveParty: (id: string) =>
    jsonRequest<{ ok: true }>(`/api/parties/${encodeURIComponent(id)}/leave`, 'POST'),
};

/** What the player sends up; the server fills in the timestamps. */
export interface NowPlayingInput {
  trackId: string;
  title: string;
  artist: string;
  album: string | null;
  albumId: string | null;
  coverId: string | null;
  duration: number | null;
  position: number;
  isPlaying: boolean;
}

/** The listening log, and everything read back out of it. */
export const history = {
  /** Reports a play that lasted long enough to count. */
  record: (play: PlayInput) => jsonRequest<{ play: PlayRecord }>('/api/history', 'POST', { play }),
  recent: (limit = 20) => request<{ plays: PlayRecord[] }>(`/api/history/recent?limit=${limit}`),
  top: (kind: 'track' | 'artist' | 'album', range: HistoryRange = 'month', limit = 20) =>
    request<{ entries: TopEntry[] }>(
      `/api/history/top?kind=${kind}&range=${range}&limit=${limit}`,
    ),
  recap: (range: HistoryRange = 'year') =>
    request<{ recap: Recap }>(`/api/history/recap?range=${range}`),
  clear: () => jsonRequest<{ deleted: number }>('/api/history', 'DELETE'),
};

/**
 * Favourites — the hearts on tracks, albums and artists.
 *
 * Every call is about the signed-in account, and every write returns the whole
 * set back so an optimistic toggle has something exact to reconcile against.
 */
export const favourites = {
  list: () => request<{ favourites: Favourites }>('/api/favourites'),
  add: (kind: FavouriteKind, id: string) =>
    jsonRequest<{ favourites: Favourites }>(
      `/api/favourites/${kind}/${encodeURIComponent(id)}`,
      'PUT',
    ),
  remove: (kind: FavouriteKind, id: string) =>
    jsonRequest<{ favourites: Favourites }>(
      `/api/favourites/${kind}/${encodeURIComponent(id)}`,
      'DELETE',
    ),
  clear: () => jsonRequest<{ deleted: number }>('/api/favourites', 'DELETE'),
  /** Folds in whatever this browser was still holding. Safe to repeat. */
  import: (ids: Partial<Record<FavouriteKind, string[]>>) =>
    jsonRequest<{ favourites: Favourites }>('/api/favourites/import', 'POST', ids),
};

/**
 * The profile showcase: featured tracks, artists and albums.
 *
 * Everything that writes is about the signed-in account — no call names a
 * user, so the only showcase anyone can change is their own. Every one of
 * these returns the whole showcase back, so a caller never has to work out
 * what moved.
 */
export const showcase = {
  mine: () => request<{ showcase: Showcase }>('/api/featured/me'),
  search: (kind: FeaturedKind, q: string, limit = 20) =>
    request<CandidateResults>(
      `/api/catalogue/search?kind=${kind}&q=${encodeURIComponent(q)}&limit=${limit}`,
    ),
  /** One of `{ libraryId }` for something here, or `{ sourceId }` for a pick. */
  add: (kind: FeaturedKind, input: { libraryId?: string; sourceId?: string }) =>
    jsonRequest<{ showcase: Showcase }>(`/api/featured/${kind}`, 'POST', input),
  remove: (itemId: string) =>
    jsonRequest<{ showcase: Showcase }>(`/api/featured/${encodeURIComponent(itemId)}`, 'DELETE'),
  move: (itemId: string, to: number) =>
    jsonRequest<{ showcase: Showcase }>(
      `/api/featured/${encodeURIComponent(itemId)}/move`,
      'POST',
      { to },
    ),
  setSlots: (input: { trackSlots?: SlotCount; artistSlots?: SlotCount; albumSlots?: SlotCount }) =>
    jsonRequest<{ showcase: Showcase }>('/api/featured/slots', 'PUT', input),
  /** Multipart, so the browser sets its own boundary; CSRF marker still goes. */
  uploadArt: (itemId: string, file: File) => {
    const form = new FormData();
    form.append('file', file);
    return request<{ showcase: Showcase }>(
      `/api/featured/${encodeURIComponent(itemId)}/art`,
      { method: 'POST', headers: { 'X-Requested-With': 'boozie-archive' }, body: form },
    );
  },
  clearArt: (itemId: string) =>
    jsonRequest<{ showcase: Showcase }>(
      `/api/featured/${encodeURIComponent(itemId)}/art`,
      'DELETE',
    ),
};

/**
 * The scrobble bridge: listening that happened somewhere else.
 *
 * Every one of these is about the signed-in account and nobody else's — the
 * only part of somebody's outside listening anyone else ever sees is the
 * now-playing status, and that arrives through `presence.live` under the same
 * visibility rules as everything else.
 */
export const scrobbles = {
  connection: () =>
    request<{ connection: ScrobbleConnection | null }>('/api/scrobbles/me'),
  connect: (input: { username: string }) =>
    jsonRequest<{ connection: ScrobbleConnection }>('/api/scrobbles/me', 'PUT', input),
  disconnect: () => jsonRequest<{ ok: true }>('/api/scrobbles/me', 'DELETE'),
  recent: (limit = 30) =>
    request<{ plays: ExternalPlay[] }>(`/api/scrobbles/recent?limit=${limit}`),
  summary: (range: HistoryRange = 'month') =>
    request<{ summary: ExternalSummary }>(`/api/scrobbles/summary?range=${range}`),
  clearPlays: () => jsonRequest<{ deleted: number }>('/api/scrobbles/plays', 'DELETE'),
};

/**
 * Playlists.
 *
 * Every response carries the whole playlist back so a caller never has to
 * guess what changed — the track count and cover move as tracks are added.
 */
export const playlists = {
  list: (ownerId?: string) =>
    request<{ playlists: Playlist[] }>(
      ownerId ? `/api/playlists?owner=${encodeURIComponent(ownerId)}` : '/api/playlists',
    ),
  get: (id: string) =>
    request<{ playlist: Playlist; entries: PlaylistEntry[] }>(
      `/api/playlists/${encodeURIComponent(id)}`,
    ),
  create: (input: { name: string; description?: string | null; visibility?: PlaylistVisibility }) =>
    jsonRequest<{ playlist: Playlist }>('/api/playlists', 'POST', input),
  update: (
    id: string,
    input: { name?: string; description?: string | null; visibility?: PlaylistVisibility },
  ) => jsonRequest<{ playlist: Playlist }>(`/api/playlists/${encodeURIComponent(id)}`, 'PATCH', input),

  /** Keep somebody else's playlist in your library, or take it back out. */
  save: (id: string) =>
    jsonRequest<{ playlist: Playlist }>(`/api/playlists/${encodeURIComponent(id)}/save`, 'PUT'),
  unsave: (id: string) =>
    jsonRequest<{ playlist: Playlist }>(`/api/playlists/${encodeURIComponent(id)}/save`, 'DELETE'),

  members: (id: string) =>
    request<{ members: PlaylistMember[] }>(`/api/playlists/${encodeURIComponent(id)}/members`),
  setMember: (id: string, userId: string, role: PlaylistRole) =>
    jsonRequest<{ members: PlaylistMember[] }>(
      `/api/playlists/${encodeURIComponent(id)}/members/${encodeURIComponent(userId)}`,
      'PUT',
      { role },
    ),
  removeMember: (id: string, userId: string) =>
    jsonRequest<{ members: PlaylistMember[] }>(
      `/api/playlists/${encodeURIComponent(id)}/members/${encodeURIComponent(userId)}`,
      'DELETE',
    ),

  /**
   * Multipart, so no JSON content type here — the browser sets its own
   * boundary — but the CSRF marker still goes along, as on every other write.
   */
  uploadCover: (id: string, file: File) => {
    const form = new FormData();
    form.append('file', file);
    return request<{ playlist: Playlist }>(`/api/playlists/${encodeURIComponent(id)}/cover`, {
      method: 'POST',
      headers: { 'X-Requested-With': 'boozie-archive' },
      body: form,
    });
  },
  clearCover: (id: string) =>
    jsonRequest<{ playlist: Playlist }>(`/api/playlists/${encodeURIComponent(id)}/cover`, 'DELETE'),
  remove: (id: string) =>
    jsonRequest<{ ok: true }>(`/api/playlists/${encodeURIComponent(id)}`, 'DELETE'),
  /** The generated "your listening" playlists, built on first ask. */
  wrapped: () =>
    request<{
      wrapped: { generator: string; playlist: Playlist; entries: PlaylistEntry[] }[];
    }>('/api/playlists/wrapped'),
  refreshWrapped: (generator: string) =>
    jsonRequest<{ playlist: Playlist; entries: PlaylistEntry[] }>(
      `/api/playlists/wrapped/${encodeURIComponent(generator)}?refresh=1`,
      'POST',
    ),

  addTracks: (id: string, trackIds: string[]) =>
    jsonRequest<{ added: number; skipped: number; playlist: Playlist }>(
      `/api/playlists/${encodeURIComponent(id)}/tracks`,
      'POST',
      { trackIds },
    ),
  removeTrack: (id: string, trackId: string) =>
    jsonRequest<{ ok: true }>(
      `/api/playlists/${encodeURIComponent(id)}/tracks/${encodeURIComponent(trackId)}`,
      'DELETE',
    ),
  moveTrack: (id: string, trackId: string, to: number) =>
    jsonRequest<{ ok: true }>(
      `/api/playlists/${encodeURIComponent(id)}/tracks/${encodeURIComponent(trackId)}/move`,
      'POST',
      { to },
    ),
};

/**
 * Radio.
 *
 * Listing and playing are open to any account; everything that changes the
 * list is refused for anyone but an admin, server-side.
 */
/**
 * Importing playlists from Navidrome. The Navidrome password is sent with each
 * call (in the body, never the URL) and the server doesn't keep it.
 */
export const navidrome = {
  status: () => request<{ enabled: boolean }>('/api/navidrome'),
  list: (credentials: { username: string; password: string }) =>
    jsonRequest<{ playlists: NavidromePlaylist[] }>('/api/navidrome/playlists', 'POST', credentials),
  import: (credentials: { username: string; password: string }, playlistIds: string[]) =>
    jsonRequest<{ results: NavidromeImportResult[]; playlists: Playlist[] }>('/api/navidrome/import', 'POST', {
      ...credentials,
      playlistIds,
    }),
};

/** The member's own Home/Library layout, plus the Home sections the server works out. */
export const home = {
  layout: () => request<{ layout: Layout }>('/api/home/layout'),
  saveLayout: (layout: Layout) => jsonRequest<{ layout: Layout }>('/api/home/layout', 'PUT', { layout }),
  resetLayout: () => jsonRequest<{ layout: Layout }>('/api/home/layout', 'DELETE'),

  rediscover: (limit = 12) => request<{ albums: Album[] }>(`/api/home/rediscover?limit=${limit}`),
  onThisDay: (limit = 8) => request<{ plays: { track: Track; playedAt: string }[] }>(`/api/home/on-this-day?limit=${limit}`),
};

export const radio = {
  list: () => request<{ stations: Station[] }>('/api/radio'),
  create: (input: {
    streamUrl: string;
    name?: string;
    homepageUrl?: string | null;
    faviconUrl?: string | null;
    country?: string | null;
    tags?: string[] | string;
  }) => jsonRequest<{ station: Station }>('/api/radio', 'POST', input),
  update: (
    id: string,
    input: { name?: string; streamUrl?: string; country?: string | null; tags?: string[]; disabled?: boolean },
  ) => jsonRequest<{ station: Station }>(`/api/radio/${encodeURIComponent(id)}`, 'PATCH', input),
  remove: (id: string) => jsonRequest<{ ok: true }>(`/api/radio/${encodeURIComponent(id)}`, 'DELETE'),
  probe: (streamUrl: string) =>
    jsonRequest<{ probe: StationProbe }>('/api/radio/probe', 'POST', { streamUrl }),
  /** Multipart, so the browser sets its own boundary; CSRF marker still goes. */
  uploadCover: (id: string, file: File) => {
    const form = new FormData();
    form.append('file', file);
    return request<{ station: Station }>(`/api/radio/${encodeURIComponent(id)}/cover`, {
      method: 'POST',
      headers: { 'X-Requested-With': 'boozie-archive' },
      body: form,
    });
  },
  clearCover: (id: string) =>
    jsonRequest<{ station: Station }>(`/api/radio/${encodeURIComponent(id)}/cover`, 'DELETE'),
  search: (q: string) =>
    request<{ results: DirectoryStation[] }>(`/api/radio/search?q=${encodeURIComponent(q)}`),
};

/** What the player reports when a track has been listened to. */
export interface PlayInput {
  trackId: string;
  title: string;
  artist: string;
  album: string | null;
  albumId: string | null;
  msPlayed: number;
  completed: boolean;
}

export const stickers = {
  providers: () => request<StickerProviders>('/api/stickers/providers'),
  gifs: (q: string, provider: 'giphy' | 'tenor') =>
    request<{ results: GifResult[] }>(
      `/api/stickers/gifs?provider=${provider}&q=${encodeURIComponent(q)}`,
    ),
  emojis: (q: string) =>
    request<{ results: EmojiResult[] }>(`/api/stickers/emojis?q=${encodeURIComponent(q)}`),
};

export const api = {
  stats: () => request<LibraryStats>('/api/stats'),
  health: () => request<{ status: string; indexed: boolean; scanning: boolean }>('/api/health'),

  artists: (params?: ListParams) => request<Page<Artist>>(`/api/artists${qs(params)}`),
  artist: (id: string) => request<ArtistDetail>(`/api/artists/${encodeURIComponent(id)}`),
  artistTracks: (id: string, params?: ListParams) =>
    request<Page<Track>>(`/api/artists/${encodeURIComponent(id)}/tracks${qs(params)}`),

  albums: (params?: ListParams) => request<Page<Album>>(`/api/albums${qs(params)}`),
  albumQualities: () => request<QualityOption[]>('/api/albums/qualities'),
  album: (id: string) => request<AlbumDetail>(`/api/albums/${encodeURIComponent(id)}`),

  tracks: (params?: ListParams) => request<Page<Track>>(`/api/tracks${qs(params)}`),
  track: (id: string) =>
    request<{ track: Track; album: Album | null; artist: Artist | null }>(
      `/api/tracks/${encodeURIComponent(id)}`,
    ),

  search: (q: string, limit = 6) => request<SearchResults>(`/api/search${qs({ q, limit })}`),
  genres: () => request<{ name: string; count: number }[]>('/api/genres'),
  keys: () => request<{ key: string; count: number }[]>('/api/keys'),
  bpmRange: () => request<{ min: number; max: number } | null>('/api/bpm-range'),
  lyrics: (trackId: string) => request<Lyrics>(`/api/lyrics/${encodeURIComponent(trackId)}`),
  linerNotes: (trackId: string) => request<LinerNotes>(`/api/liner-notes/${encodeURIComponent(trackId)}`),
  years: () => request<{ year: number; count: number }[]>('/api/years'),
  recent: (limit = 18) => request<Album[]>(`/api/recent${qs({ limit })}`),
};

/** Media URLs are used directly by <audio>/<img>, so they are plain strings. */
export const mediaUrl = {
  /**
   * Where to point the audio element.
   *
   * A radio id resolves to the relay rather than the library, so every caller
   * — the player, the crossfade preload, the download link — gets the right
   * URL without having to know which kind of thing it is holding.
   */
  stream: (trackId: string) =>
    trackId.startsWith('rd_')
      ? apiUrl(`/api/radio/${encodeURIComponent(trackId)}/stream`)
      : apiUrl(`/api/stream/${encodeURIComponent(trackId)}`),
  download: (trackId: string) => apiUrl(`/api/download/${encodeURIComponent(trackId)}`),
  /** A whole album or playlist as one .zip, built as it is sent. */
  downloadAlbum: (albumId: string) => apiUrl(`/api/download/album/${encodeURIComponent(albumId)}`),
  downloadPlaylist: (playlistId: string) =>
    apiUrl(`/api/download/playlist/${encodeURIComponent(playlistId)}`),
  cover: (id: string, size: 128 | 320 | 640 = 320) =>
    apiUrl(`/api/cover/${encodeURIComponent(id)}?size=${size}`),
  /** A digital booklet, addressed by its position in the album's list. */
  booklet: (albumId: string, index: number) =>
    apiUrl(`/api/booklet/${encodeURIComponent(albumId)}/${index}`),
};

/** Remote control between your own devices (backend lib/devices.ts). */
export const devicesApi = {
  reportDevice: (body: { deviceId: string; name: string; kind: DeviceKind; controllable: boolean; state: Omit<DeviceState, 'reportedAt'> | null }) =>
    jsonRequest<{ commands: DeviceCommand[]; controlled: boolean; name: string }>('/api/devices/self', 'PUT', body),
  devices: () => request<{ devices: Device[]; version: number }>('/api/devices'),
  /** Long-poll: answers when the list changes after `since`, or after ~20 s. */
  devicesWait: (since: number | undefined, signal: AbortSignal) =>
    request<{ devices: Device[]; version: number }>(
      since === undefined ? '/api/devices' : `/api/devices?since=${since}`,
      { signal },
    ),
  /** Long-poll: this device's commands, the moment one arrives (or empty after ~20 s). */
  waitCommands: (deviceId: string, signal: AbortSignal) =>
    request<{ commands: DeviceCommand[] }>(`/api/devices/self/commands?deviceId=${encodeURIComponent(deviceId)}`, { signal }),
  sendDeviceCommand: (deviceId: string, command: DeviceCommandName, args?: Record<string, unknown>) =>
    jsonRequest<{ ok: true; id: string }>(`/api/devices/${encodeURIComponent(deviceId)}/commands`, 'POST', { command, args }),
  renameDevice: (deviceId: string, name: string) =>
    jsonRequest<{ device: Device }>(`/api/devices/${encodeURIComponent(deviceId)}`, 'PATCH', { name }),
  forgetDevice: (deviceId: string) => jsonRequest<{ ok: true }>(`/api/devices/${encodeURIComponent(deviceId)}`, 'DELETE'),
  lookupTracks: (ids: string[]) => jsonRequest<{ tracks: Track[] }>('/api/devices/tracks', 'POST', { ids }),
};
