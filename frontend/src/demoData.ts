export const DRIVER = {
  name: 'Ana Souza',
  firstName: 'Ana',
  initials: 'AS',
  vehicle: 'Honda CG 160 • Motorcycle',
  plate: 'SPD-4A21',
  rating: '4.9',
  deliveriesToday: 4,
  earningsToday: 'R$ 86.50',
} as const;

export const OFFER = {
  id: 'demo-offer-01',
  restaurant: 'Cantina da Praça',
  restaurantAddress: 'Rua das Flores, 120 • Centro',
  customer: 'Marina L.',
  dropoffAddress: 'Rua Augusta, 1500 • Consolação',
  distanceToPickup: '1.2 km',
  tripDistance: '2.4 km',
  eta: '22 min',
  payout: 'R$ 18.50',
  ttlSeconds: 20,
} as const;

export type TabId = 'home' | 'offers' | 'earnings' | 'profile';

export const OFFER_HISTORY = [
  {
    id: 'history-01',
    restaurant: 'Padaria Aurora',
    neighborhood: 'Bela Vista',
    time: '11:32',
    payout: 'R$ 12.40',
    status: 'Declined',
    tone: 'muted',
  },
  {
    id: 'history-02',
    restaurant: 'Sushi da Esquina',
    neighborhood: 'Consolação',
    time: '10:58',
    payout: 'R$ 21.90',
    status: 'Expired',
    tone: 'warm',
  },
  {
    id: 'history-03',
    restaurant: 'Café do Largo',
    neighborhood: 'República',
    time: '10:21',
    payout: 'R$ 15.60',
    status: 'Accepted',
    tone: 'green',
  },
] as const;

export const EARNINGS_ACTIVITY = [
  { id: 'earning-01', label: 'Delivery completed', time: '11:08', value: '+ R$ 14.90' },
  { id: 'earning-02', label: 'Tip received', time: '10:52', value: '+ R$ 4.00' },
  { id: 'earning-03', label: 'Peak bonus', time: '10:30', value: '+ R$ 8.50' },
] as const;
