import { useState, useEffect } from 'react';
import { Link } from 'react-router-dom';

interface Auction {
  id: number;
  item: {
    name: string;
    description: string;
    imageUrl?: string;
  };
  currentPrice: number;
  status: string;
  startTime?: string;
  endTime: string;
}

const AuctionList = () => {
  const [auctions, setAuctions] = useState<Auction[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    fetch('http://localhost:9000/api/auctions/all')
      .then(res => {
        if (!res.ok) throw new Error(`HTTP error! status: ${res.status}`);
        return res.json();
      })
      .then(data => {
        const allAuctions = Array.isArray(data) ? data : [data];
        setAuctions(
          allAuctions
            .filter((a: any) => a.status === 'ACTIVE' || a.status === 'SCHEDULED')
            .sort((a: any, b: any) => (a.status === b.status ? 0 : a.status === 'ACTIVE' ? -1 : 1))
        );
        setLoading(false);
      })
      .catch(err => {
        console.error('Fetch error:', err);
        setError('Could not connect to the backend. Please ensure the Gateway and Backend are running.');
        setLoading(false);
      });
  }, []);

  if (loading) return <div className="container">Loading auctions...</div>;
  if (error) return <div className="container" style={{color: 'var(--danger)'}}>{error}</div>;

  return (
    <div>
      <h1>Live &amp; Upcoming Auctions</h1>
      {auctions.length === 0 ? (
        <p>No active or scheduled auctions found. Seed some data to get started!</p>
      ) : (
        <div className="auction-grid">
          {auctions.map(auction => (
            <div key={auction.id} className="card" style={{position: 'relative'}}>
              <div style={{
                position: 'absolute', top: '12px', right: '12px',
                background: auction.status === 'SCHEDULED' ? '#d97706' : 'var(--success)',
                color: 'white', padding: '0.25rem 0.6rem', borderRadius: '4px',
                fontSize: '0.75rem', fontWeight: 'bold', zIndex: 10
              }}>
                {auction.status === 'SCHEDULED' ? 'Upcoming' : 'Live'}
              </div>
              {auction.item?.imageUrl && (
                <img 
                  src={auction.item.imageUrl.startsWith('http') ? auction.item.imageUrl : `http://localhost:9000${auction.item.imageUrl}`} 
                  alt="Auction Item" 
                  style={{width: '100%', height: '150px', objectFit: 'cover', borderRadius: '0.375rem', marginBottom: '1rem'}} 
                />
              )}
              <h3 style={{marginTop: 0}}>{auction.item?.name || (auction as any).itemName || 'Unnamed Item'}</h3>
              <p className="price-tag">${auction.currentPrice}</p>
              {auction.status === 'SCHEDULED' && auction.startTime && (
                <p>Starts: {new Date(auction.startTime).toLocaleString()}</p>
              )}
              <p>Ends: {new Date(auction.endTime).toLocaleString()}</p>
              <Link to={`/auction/${auction.id}`} className="btn btn-primary" style={{textDecoration: 'none', display: 'inline-block', marginTop: '1rem'}}>
                {auction.status === 'SCHEDULED' ? 'View Upcoming Auction' : 'View Live Auction'}
              </Link>
            </div>
          ))}
        </div>
      )}
    </div>
  );
};

export default AuctionList;
