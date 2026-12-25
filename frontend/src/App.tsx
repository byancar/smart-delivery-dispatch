import { useEffect, useState, type ComponentType, type SVGProps } from 'react';
import {
  DRIVER,
  EARNINGS_ACTIVITY,
  OFFER,
  OFFER_HISTORY,
  type TabId,
} from './demoData';
import {
  BatteryIcon,
  CheckIcon,
  ChevronRightIcon,
  ClockIcon,
  HomeIcon,
  MapPinIcon,
  NavigationIcon,
  ReceiptIcon,
  SignalIcon,
  StoreIcon,
  UserIcon,
  WalletIcon,
  WifiIcon,
} from './icons';
import './styles.css';

type OfferState = 'pending' | 'accepted' | 'rejected' | 'expired';
type DeliveryPhase = 'assigned' | 'picked_up' | 'delivered';
type IconComponent = ComponentType<SVGProps<SVGSVGElement>>;

const TABS: ReadonlyArray<{ id: TabId; label: string; Icon: IconComponent }> = [
  { id: 'home', label: 'Home', Icon: HomeIcon },
  { id: 'offers', label: 'Offers', Icon: ReceiptIcon },
  { id: 'earnings', label: 'Earnings', Icon: WalletIcon },
  { id: 'profile', label: 'Profile', Icon: UserIcon },
];

const DELIVERY_STEPS = ['Accepted', 'Pickup', 'Delivery'] as const;

function formatCountdown(totalSeconds: number): string {
  return `00:${String(Math.max(0, totalSeconds)).padStart(2, '0')}`;
}

export default function App() {
  const [online, setOnline] = useState(true);
  const [offerSeconds, setOfferSeconds] = useState<number>(OFFER.ttlSeconds);
  const [offerState, setOfferState] = useState<OfferState>('pending');
  const [phase, setPhase] = useState<DeliveryPhase | null>(null);
  const [tab, setTab] = useState<TabId>('home');

  useEffect(() => {
    if (!online || offerState !== 'pending' || offerSeconds <= 0) {
      return undefined;
    }
    const timeoutId = window.setTimeout(() => {
      setOfferSeconds((current) => current - 1);
    }, 1000);
    return () => window.clearTimeout(timeoutId);
  }, [online, offerState, offerSeconds]);

  useEffect(() => {
    if (online && offerState === 'pending' && offerSeconds === 0) {
      setOfferState('expired');
    }
  }, [online, offerState, offerSeconds]);

  const restartDemoOffer = () => {
    setOfferState('pending');
    setOfferSeconds(OFFER.ttlSeconds);
    setPhase(null);
    setTab('home');
  };

  const acceptOffer = () => {
    setOfferState('accepted');
    setPhase('assigned');
    setTab('home');
  };

  const advanceDelivery = () => {
    setPhase((current) => {
      if (current === 'assigned') return 'picked_up';
      if (current === 'picked_up') return 'delivered';
      return current;
    });
  };

  const statusMessage = phase
    ? phase === 'delivered'
      ? 'Delivery completed.'
      : 'Delivery in progress.'
    : !online && offerState === 'pending'
      ? 'You are offline.'
      : offerState === 'rejected'
        ? 'Offer declined.'
        : offerState === 'expired'
          ? 'Offer expired.'
          : 'Offer available.';

  return (
    <div className="app-stage">
      <main className="phone" aria-label="Driver phone simulator">
        <div className="phone-screen">
          <StatusBar />
          <div className="notch" aria-hidden="true" />

          <header className="app-header">
            <div className="brand">
              <div className="brand-mark" aria-hidden="true">
                <span>S</span>
                <span>D</span>
              </div>
              <div>
                <p className="brand-name">Smart Delivery</p>
                <p className="brand-caption">driver app</p>
              </div>
            </div>
            <button
              type="button"
              className={`online-switch ${online ? 'is-online' : ''}`}
              role="switch"
              aria-checked={online}
              aria-label="Offer availability"
              onClick={() => setOnline((current) => !current)}
            >
              <span className="switch-dot" aria-hidden="true" />
              {online ? 'Online' : 'Offline'}
            </button>
          </header>

          <p className="sr-only" role="status" aria-live="polite">
            {statusMessage}
          </p>

          <div className="screen-scroll">
            {tab === 'home' && (
              <HomeView
                online={online}
                offerState={offerState}
                offerSeconds={offerSeconds}
                phase={phase}
                onAccept={acceptOffer}
                onReject={() => setOfferState('rejected')}
                onAdvance={advanceDelivery}
                onRestart={restartDemoOffer}
                onGoOnline={() => setOnline(true)}
              />
            )}
            {tab === 'offers' && <OffersView />}
            {tab === 'earnings' && <EarningsView />}
            {tab === 'profile' && <ProfileView />}
          </div>

          <nav className="tab-bar" aria-label="Main navigation">
            {TABS.map(({ id, label, Icon }) => {
              const isActive = tab === id;
              return (
                <button
                  key={id}
                  type="button"
                  className={`tab-item ${isActive ? 'is-active' : ''}`}
                  aria-current={isActive ? 'page' : undefined}
                  onClick={() => setTab(id)}
                >
                  <span className="tab-icon">
                    <Icon />
                    {id === 'offers' && (
                      <span className="tab-badge" aria-hidden="true">
                        1
                      </span>
                    )}
                  </span>
                  <span>{label}</span>
                </button>
              );
            })}
          </nav>
        </div>
      </main>
      <p className="stage-caption">Local prototype • simulated orders only</p>
    </div>
  );
}

function StatusBar() {
  return (
    <div className="status-bar" aria-hidden="true">
      <span className="status-time">09:41</span>
      <span className="status-icons">
        <SignalIcon />
        <WifiIcon />
        <BatteryIcon />
      </span>
    </div>
  );
}

type HomeViewProps = {
  online: boolean;
  offerState: OfferState;
  offerSeconds: number;
  phase: DeliveryPhase | null;
  onAccept: () => void;
  onReject: () => void;
  onAdvance: () => void;
  onRestart: () => void;
  onGoOnline: () => void;
};

function HomeView({
  online,
  offerState,
  offerSeconds,
  phase,
  onAccept,
  onReject,
  onAdvance,
  onRestart,
  onGoOnline,
}: HomeViewProps) {
  return (
    <section className="home-view" aria-label="Home">
      <div className="greeting">
        <div>
          <p className="eyebrow">SÃO PAULO • LOCAL PROTOTYPE</p>
          <h1>Hi, {DRIVER.firstName}</h1>
          <p className="greeting-copy">Ready for another route?</p>
        </div>
        <span className="demo-chip">Simulated data</span>
      </div>

      <MapPreview />

      <div className="content-stack">
        {phase && <ActiveDeliveryCard phase={phase} onAdvance={onAdvance} onRestart={onRestart} />}

        {!phase && offerState === 'pending' && online && (
          <OfferCard seconds={offerSeconds} onAccept={onAccept} onReject={onReject} />
        )}

        {!phase && offerState === 'pending' && !online && (
          <OfflineCard onGoOnline={onGoOnline} />
        )}

        {!phase && (offerState === 'rejected' || offerState === 'expired') && (
          <OutcomeCard kind={offerState} onRestart={onRestart} />
        )}
      </div>

      <dl className="stats-strip" aria-label="Today's summary">
        <div className="stat">
          <dt>Today</dt>
          <dd>{DRIVER.earningsToday}</dd>
        </div>
        <div className="stat">
          <dt>Deliveries</dt>
          <dd>{DRIVER.deliveriesToday}</dd>
        </div>
        <div className="stat">
          <dt>Rating</dt>
          <dd>{DRIVER.rating}</dd>
        </div>
      </dl>
    </section>
  );
}

function MapPreview() {
  return (
    <div className="map-card">
      <svg
        className="map-art"
        viewBox="0 0 360 190"
        role="img"
        aria-label="Illustrated map of São Paulo with a dotted route from the driver to the restaurant"
      >
        <defs>
          <linearGradient id="map-background" x1="0" y1="0" x2="1" y2="1">
            <stop offset="0%" stopColor="#e8f0e8" />
            <stop offset="100%" stopColor="#dce8df" />
          </linearGradient>
        </defs>
        <rect width="360" height="190" fill="url(#map-background)" />

        <g fill="#d0dfd4" opacity="0.7">
          <path d="M16 20h64v40H16zM108 12h38v66h-38zM182 24h56v32h-56zM278 14h62v50h-62z" />
          <path d="M18 96h48v64H18zM100 100h62v24h-62zM202 112h38v56h-38zM280 102h56v28h-56z" />
          <path d="M24 164h74v18H24zM172 164h46v18h-46zM278 148h58v34h-58z" />
        </g>

        <g stroke="#f9fcf8" strokeWidth="13" strokeLinecap="round" fill="none">
          <path d="M-8 82h376" />
          <path d="M88 -6c4 45 30 81 27 134s-16 44-19 70" />
          <path d="M236 -8c-4 47-21 80-18 130s17 48 18 76" />
          <path d="M-10 156c70-22 170 9 372-22" />
        </g>

        <g stroke="#b9ccc0" strokeWidth="1.4" fill="none" opacity="0.8">
          <path d="M24 46h64M130 30h38M192 40h46M288 34h46M134 112h58M286 116h44" />
          <path d="M52 96v64M148 82v78M252 82v38M316 82v28" />
        </g>

        <path
          d="M68 145c32-6 42-52 92-50 38 2 42 28 76 23 24-4 38-24 50-42"
          fill="none"
          stroke="#fff"
          strokeWidth="8"
          strokeLinecap="round"
        />
        <path
          d="M68 145c32-6 42-52 92-50 38 2 42 28 76 23 24-4 38-24 50-42"
          fill="none"
          stroke="#0c7a60"
          strokeWidth="4"
          strokeLinecap="round"
          strokeDasharray="1 9"
        />

        <g>
          <circle cx="68" cy="145" r="10" fill="#102a22" stroke="#fff" strokeWidth="3" />
          <circle cx="68" cy="145" r="3.5" fill="#fff" />
          <circle cx="160" cy="95" r="11" fill="#fff" stroke="#ff7a45" strokeWidth="4" />
          <circle cx="160" cy="95" r="3.5" fill="#ff7a45" />
          <circle cx="286" cy="76" r="9" fill="#102a22" stroke="#fff" strokeWidth="3" />
          <circle cx="286" cy="76" r="3" fill="#fff" />
        </g>
      </svg>
      <span className="map-chip map-chip-left">São Paulo</span>
      <span className="map-chip map-chip-right">Illustrated map</span>
    </div>
  );
}

type OfferCardProps = {
  seconds: number;
  onAccept: () => void;
  onReject: () => void;
};

function OfferCard({ seconds, onAccept, onReject }: OfferCardProps) {
  const percent = Math.max(0, Math.min(100, (seconds / OFFER.ttlSeconds) * 100));

  return (
    <article className="offer-card" aria-labelledby="offer-title">
      <div className="offer-head">
        <div>
          <p className="badge badge-orange">New offer</p>
          <h2 id="offer-title">{OFFER.restaurant}</h2>
          <p className="offer-subtitle">Pickup is {OFFER.distanceToPickup} away</p>
        </div>
        <div className="countdown-wrap">
          <span
            className="countdown"
            role="timer"
            aria-label="Time left to accept the offer"
          >
            {formatCountdown(seconds)}
          </span>
          <span className="countdown-label">to respond</span>
        </div>
      </div>

      <div className="route">
        <div className="route-row">
          <span className="route-dot route-dot-pickup" aria-hidden="true">
            <StoreIcon />
          </span>
          <div>
            <p className="route-label">Pickup</p>
            <p className="route-value">{OFFER.restaurant}</p>
            <p className="route-address">{OFFER.restaurantAddress}</p>
          </div>
        </div>
        <div className="route-connector" aria-hidden="true" />
        <div className="route-row">
          <span className="route-dot route-dot-dropoff" aria-hidden="true">
            <MapPinIcon />
          </span>
          <div>
            <p className="route-label">Delivery to {OFFER.customer}</p>
            <p className="route-value">{OFFER.dropoffAddress}</p>
            <p className="route-address">
              {OFFER.tripDistance} • {OFFER.eta} trip
            </p>
          </div>
        </div>
      </div>

      <div className="countdown-track" aria-hidden="true">
        <span style={{ width: `${percent}%` }} />
      </div>

      <div className="offer-total">
        <span>Your payout</span>
        <strong>{OFFER.payout}</strong>
      </div>

      <div className="offer-actions">
        <button
          type="button"
          className="button button-secondary"
          aria-label="Decline offer"
          onClick={onReject}
        >
          Decline
        </button>
        <button
          type="button"
          className="button button-primary"
          aria-label="Accept offer"
          onClick={onAccept}
        >
          Accept
        </button>
      </div>
      <p className="fine-print">Local simulation • simulated orders only.</p>
    </article>
  );
}

function OfflineCard({ onGoOnline }: { onGoOnline: () => void }) {
  return (
    <article className="state-card state-card-offline" aria-labelledby="offline-title">
      <div className="state-icon" aria-hidden="true">
        <ClockIcon />
      </div>
      <p className="badge badge-muted">Paused</p>
      <h2 id="offline-title">You are offline</h2>
      <p className="state-copy">Go online to receive new offers nearby.</p>
      <button type="button" className="button button-primary button-wide" onClick={onGoOnline}>
        Go online
      </button>
    </article>
  );
}

function OutcomeCard({
  kind,
  onRestart,
}: {
  kind: 'rejected' | 'expired';
  onRestart: () => void;
}) {
  const isRejected = kind === 'rejected';
  return (
    <article className="state-card" aria-labelledby="outcome-title">
      <div className="state-icon" aria-hidden="true">
        {isRejected ? <NavigationIcon /> : <ClockIcon />}
      </div>
      <p className="badge badge-muted">{isRejected ? 'All good' : 'Time is up'}</p>
      <h2 id="outcome-title">{isRejected ? 'Offer declined' : 'Offer expired'}</h2>
      <p className="state-copy">
        {isRejected
          ? 'We are still looking for offers for you.'
          : 'This order was offered to another driver.'}
      </p>
      <button
        type="button"
        className="button button-primary button-wide"
        onClick={onRestart}
      >
        Simulate another offer
      </button>
    </article>
  );
}

function ActiveDeliveryCard({
  phase,
  onAdvance,
  onRestart,
}: {
  phase: DeliveryPhase;
  onAdvance: () => void;
  onRestart: () => void;
}) {
  const stepIndex = phase === 'assigned' ? 1 : phase === 'picked_up' ? 2 : 3;
  const isDelivered = phase === 'delivered';
  const badge = isDelivered ? 'Completed' : phase === 'assigned' ? 'Order accepted' : 'Order picked up';
  const title = isDelivered
    ? 'Delivery completed'
    : phase === 'assigned'
      ? 'Delivery in progress'
      : 'On the way to the drop-off';
  const copy = isDelivered
    ? `Nice, ${DRIVER.firstName}! We added ${OFFER.payout} to your earnings today.`
    : phase === 'assigned'
      ? `Pick up the order at ${OFFER.restaurant}.`
      : `Deliver to ${OFFER.dropoffAddress}.`;

  return (
    <article className={`active-card ${isDelivered ? 'is-delivered' : ''}`} aria-labelledby="active-title">
      <div className="active-head">
        <div>
          <p className={`badge ${isDelivered ? 'badge-green' : 'badge-green-soft'}`}>{badge}</p>
          <h2 id="active-title">{title}</h2>
        </div>
        {isDelivered && (
          <span className="success-mark" aria-hidden="true">
            <CheckIcon />
          </span>
        )}
      </div>

      <ol className="stepper" aria-label="Delivery progress">
        {DELIVERY_STEPS.map((step, index) => {
          const className = index < stepIndex ? 'is-done' : index === stepIndex ? 'is-current' : '';
          return (
            <li key={step} className={className} aria-current={index === stepIndex ? 'step' : undefined}>
              <span className="stepper-dot" aria-hidden="true">
                {index < stepIndex ? <CheckIcon /> : index + 1}
              </span>
              <span>{step}</span>
            </li>
          );
        })}
      </ol>

      <p className="active-copy">{copy}</p>

      <div className="mini-route">
        <span className="route-dot route-dot-pickup" aria-hidden="true">
          <StoreIcon />
        </span>
        <div>
          <p className="route-label">Pickup</p>
          <p className="route-value">{OFFER.restaurant}</p>
        </div>
      </div>
      <div className="mini-route">
        <span className="route-dot route-dot-dropoff" aria-hidden="true">
          <MapPinIcon />
        </span>
        <div>
          <p className="route-label">Delivery to {OFFER.customer}</p>
          <p className="route-value">{OFFER.dropoffAddress}</p>
        </div>
      </div>

      {isDelivered ? (
        <button type="button" className="button button-primary button-wide" onClick={onRestart}>
          New demo offer
        </button>
      ) : (
        <button type="button" className="button button-primary button-wide" onClick={onAdvance}>
          {phase === 'assigned' ? 'Confirm pickup' : 'Complete delivery'}
        </button>
      )}
    </article>
  );
}

function OffersView() {
  return (
    <section className="tab-view" aria-labelledby="offers-heading">
      <div className="view-heading">
        <div>
          <p className="eyebrow">SIMULATED HISTORY</p>
          <h1 id="offers-heading">Today’s offers</h1>
        </div>
        <span className="demo-chip">Simulated data</span>
      </div>
      <div className="history-list">
        {OFFER_HISTORY.map((item) => (
          <article className="history-card" key={item.id}>
            <div className="history-top">
              <div>
                <p className="history-restaurant">{item.restaurant}</p>
                <p className="history-address">{item.neighborhood} • {item.time}</p>
              </div>
              <strong className="history-payout">{item.payout}</strong>
            </div>
            <div className="history-bottom">
              <span className={`history-status history-status-${item.tone}`}>{item.status}</span>
              <ChevronRightIcon className="history-chevron" />
            </div>
          </article>
        ))}
      </div>
      <p className="fine-print">
        This list shows simulated offer history.
      </p>
    </section>
  );
}

function EarningsView() {
  return (
    <section className="tab-view" aria-labelledby="earnings-heading">
      <div className="view-heading">
        <div>
          <p className="eyebrow">THURSDAY • SÃO PAULO</p>
          <h1 id="earnings-heading">Today’s earnings</h1>
        </div>
        <span className="demo-chip">Simulated data</span>
      </div>

      <div className="earnings-hero">
        <p>Total earned</p>
        <strong>{DRIVER.earningsToday}</strong>
        <span>+ R$ 18.50 compared with yesterday</span>
      </div>

      <div className="activity-list">
        <p className="section-label">Recent activity</p>
        {EARNINGS_ACTIVITY.map((item) => (
          <div className="activity-row" key={item.id}>
            <div className="activity-icon" aria-hidden="true">
              <WalletIcon />
            </div>
            <div className="activity-copy">
              <p>{item.label}</p>
              <span>{item.time}</span>
            </div>
            <strong>{item.value}</strong>
          </div>
        ))}
      </div>
      <p className="fine-print">Amounts are simulated.</p>
    </section>
  );
}

function ProfileView() {
  return (
    <section className="tab-view" aria-labelledby="profile-heading">
      <div className="view-heading">
        <div>
          <p className="eyebrow">DEMO ACCOUNT</p>
          <h1 id="profile-heading">Your profile</h1>
        </div>
        <span className="demo-chip">Simulated data</span>
      </div>

      <div className="profile-card">
        <div className="profile-avatar" aria-hidden="true">{DRIVER.initials}</div>
        <h2>{DRIVER.name}</h2>
        <p>Delivery partner since 2025</p>
        <span className="rating-pill">★ {DRIVER.rating} rating</span>
      </div>

      <dl className="profile-details">
        <div>
          <dt>Vehicle</dt>
          <dd>{DRIVER.vehicle}</dd>
        </div>
        <div>
          <dt>Demo license plate</dt>
          <dd>{DRIVER.plate}</dd>
        </div>
        <div>
          <dt>Deliveries today</dt>
          <dd>{DRIVER.deliveriesToday}</dd>
        </div>
      </dl>

      <div className="profile-note">
        <strong>Demo mode</strong>
        <p>
          This prototype uses simulated data and runs locally in your browser.
        </p>
      </div>
    </section>
  );
}
