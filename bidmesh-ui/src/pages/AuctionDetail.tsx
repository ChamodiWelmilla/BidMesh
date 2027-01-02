import { useState, useEffect, useContext, useRef } from 'react';
import { useParams } from 'react-router-dom';
import { WebSocketService } from '../services/WebSocketService';
import { AuthContext } from '../App';
import toast from 'react-hot-toast';

interface Auction {
  id: number;
  item: {
    id: number;
    name: string;
    description: string;
    imageUrl?: string;
  };
  currentPrice: number;
  bidCount: number;
  status: string;
  startTime?: string;
  endTime?: string;
}

interface BidNotification {
  bidId: number;
  auctionId: number;
  currentPrice: number;
  lastBidder: string;
  bidCount: number;
}

const AuctionDetail = () => {
  const auth = useContext(AuthContext);
  const { id } = useParams<{ id: string }>();
  const [auction, setAuction] = useState<Auction | null>(null);
  const [bidAmount, setBidAmount] = useState('');
  const [message, setMessage] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const pendingBidRequest = useRef<{ amount: string; key: string } | null>(null);

  useEffect(() => {
    const seenBidIds = new Set<number>();
    // Fetch initial data
    setLoading(true);
    fetch(`http://localhost:9000/api/auctions/${id}`)
      .then(res => {
        if (!res.ok) throw new Error('Auction not found');
        return res.json();
      })
      .then(data => {
        setAuction(data);
        setLoading(false);
      })
      .catch(err => {
        setError(err.message);
        setLoading(false);
      });

    // Connect WebSocket
    const ws = auth?.token
      ? new WebSocketService((notification: BidNotification) => {
          if (seenBidIds.has(notification.bidId)) return;
          seenBidIds.add(notification.bidId);
          if (seenBidIds.size > 512) {
            const oldestBidId = seenBidIds.values().next().value;
            if (oldestBidId !== undefined) seenBidIds.delete(oldestBidId);
          }
          setAuction(prev => prev ? {
            ...prev,
            currentPrice: notification.currentPrice,
            bidCount: notification.bidCount
          } : null);
          setMessage(`New bid by ${notification.lastBidder}!`);
          setTimeout(() => setMessage(''), 5000);
        }, Number(id), auth.token)
      : null;

    ws?.activate();
    return () => ws?.deactivate();
  }, [id, auth?.token]);

  useEffect(() => {
    if (!auction) return;
    const targetTime =
      auction.status === 'SCHEDULED'
        ? auction.startTime
        : auction.status === 'ACTIVE'
          ? auction.endTime
          : undefined;
    if (!targetTime) return;
    const delayMs = new Date(targetTime).getTime() - Date.now() + 5500;
    if (delayMs <= 0 || delayMs > 2147483647) return;
    const timer = window.setTimeout(() => {
      fetch(`http://localhost:9000/api/auctions/${id}`)
        .then(res => (res.ok ? res.json() : null))
        .then(data => {
          if (data) setAuction(data);
        })
        .catch(() => {});
    }, delayMs);
    return () => window.clearTimeout(timer);
  }, [auction?.status, auction?.startTime, auction?.endTime, id]);

  const handleBid = async (e: React.FormEvent) => {
    e.preventDefault();
    const submittedAmount = bidAmount.trim();
    const pendingRequest = pendingBidRequest.current;
    const idempotencyKey = pendingRequest?.amount === submittedAmount
      ? pendingRequest.key
      : crypto.randomUUID();
    pendingBidRequest.current = { amount: submittedAmount, key: idempotencyKey };

    try {
      const response = await fetch(`http://localhost:9000/api/auctions/${id}/bids`, {
        method: 'POST',
        headers: { 
          'Content-Type': 'application/json',
          'Idempotency-Key': idempotencyKey,
          ...auth?.getAuthHeader()
        },
        body: JSON.stringify({ amount: Number(bidAmount) })
      });

      if (!response.ok) {
        if (response.status < 500) pendingBidRequest.current = null;
        if (response.status === 403) {
          toast.error('Access Denied: Only regular users can place bids.');
        } else {
          const err = await response.json().catch(() => ({ message: 'Bid failed' }));
          toast.error(err.message || 'Bid failed');
        }
      } else {
        pendingBidRequest.current = null;
        setBidAmount('');
      }
    } catch (err) {
      toast.error('Network error while placing bid');
    }
  };

  const handleImageUpload = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file || !auction?.item?.id) return;

    const formData = new FormData();
    formData.append('file', file);

    const toastId = toast.loading('Uploading image...');
    try {
      const response = await fetch(`http://localhost:9000/api/items/${auction.item.id}/image`, {
        method: 'POST',
        headers: auth?.getAuthHeader(),
        body: formData
      });

      if (response.ok) {
        toast.success('Image uploaded successfully', { id: toastId });
        // Refresh auction to get new image URL
        fetch(`http://localhost:9000/api/auctions/${id}`)
          .then(res => res.json())
          .then(data => setAuction(data));
      } else {
        toast.error('Failed to upload image', { id: toastId });
      }
    } catch (err) {
      toast.error('Network error uploading image', { id: toastId });
    }
  };

  if (loading) return <div className="container">Loading auction details...</div>;
  if (error || !auction) return <div className="container" style={{color: 'var(--danger)'}}>Error: {error || 'Auction not found'}</div>;

  return (
    <div className="card" style={{maxWidth: '600px', margin: '2rem auto'}}>
      {auction.item?.imageUrl && (
        <img 
          src={auction.item.imageUrl.startsWith('http') ? auction.item.imageUrl : `http://localhost:9000${auction.item.imageUrl}`} 
          alt={auction.item.name} 
          style={{width: '100%', height: '300px', objectFit: 'cover', borderRadius: '0.5rem', marginBottom: '1rem'}} 
        />
      )}
      <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start'}}>
        <div>
          <h2>{auction.item?.name || (auction as any).itemName || 'Unnamed Item'}</h2>
          <p>{auction.item?.description || (auction as any).description || 'No description available'}</p>
        </div>
        {auth?.role === 'ROLE_ADMIN' && auction.status !== 'COMPLETED' && (
          <div style={{display: 'flex', gap: '0.5rem', flexWrap: 'wrap', justifyContent: 'flex-end'}}>
            {auction.bidCount > 0 ? (
              <div 
                className="btn" 
                title="Cannot change image after bidding has started"
                style={{
                  border: '1px solid #ccc', 
                  color: '#999', 
                  cursor: 'not-allowed', 
                  fontSize: '0.8rem', 
                  padding: '0.25rem 0.5rem',
                  background: '#f3f4f6'
                }}
              >
                {auction.item?.imageUrl ? 'Edit Image' : 'Upload Image'}
              </div>
            ) : (
              <label 
                className="btn" 
                title="Upload or edit image"
                style={{
                  border: '1px solid var(--primary)', 
                  color: 'var(--primary)', 
                  cursor: 'pointer', 
                  fontSize: '0.8rem', 
                  padding: '0.25rem 0.5rem',
                  background: 'transparent'
                }}
              >
                {auction.item?.imageUrl ? 'Edit Image' : 'Upload Image'}
                <input 
                  type="file" 
                  accept="image/*" 
                  style={{display: 'none'}} 
                  onChange={handleImageUpload} 
                />
              </label>
            )}
            <button 
              onClick={async () => {
                if (auction.bidCount > 0) return;
                if (!window.confirm("Are you sure you want to delete this auction?")) return;
                try {
                  const res = await fetch(`http://localhost:9000/api/auctions/${id}`, {
                    method: 'DELETE',
                    headers: auth?.getAuthHeader()
                  });
                  if (res.ok) {
                    toast.success('Auction deleted successfully');
                    window.location.href = '/'; 
                  } else {
                    const err = await res.json().catch(()=>({message: 'Failed to delete'}));
                    toast.error(err.message || 'Failed to delete auction');
                  }
                } catch (err) { toast.error('Network error'); }
              }}
              disabled={auction.bidCount > 0}
              title={auction.bidCount > 0 ? "Cannot delete an auction that has bids" : "Delete Auction"}
              className="btn" 
              style={{
                border: `1px solid ${auction.bidCount > 0 ? '#ccc' : 'var(--danger)'}`,
                color: auction.bidCount > 0 ? '#999' : 'var(--danger)',
                cursor: auction.bidCount > 0 ? 'not-allowed' : 'pointer',
                fontSize: '0.8rem', padding: '0.25rem 0.5rem', 
                background: auction.bidCount > 0 ? '#f3f4f6' : 'transparent'
              }}
            >
              Delete Auction
            </button>
          </div>
        )}
      </div>
      
      <div style={{textAlign: 'center', margin: '2rem 0'}}>
        <span style={{
          display: 'inline-block',
          marginBottom: '0.75rem',
          padding: '0.25rem 0.75rem',
          borderRadius: '9999px',
          fontSize: '0.8rem',
          fontWeight: 'bold',
          color: 'white',
          background: auction.status === 'SCHEDULED' ? '#d97706' : auction.status === 'COMPLETED' ? 'var(--danger)' : 'var(--success)'
        }}>
          {auction.status === 'SCHEDULED' ? 'Upcoming' : auction.status === 'COMPLETED' ? 'Ended' : 'Live'}
        </span>
        <div>
          <span style={{fontSize: '1rem', color: '#666'}}>Current Price</span>
          <div className="price-tag" style={{fontSize: '3rem'}}>${auction.currentPrice}</div>
        </div>
        {auction.startTime && (
          <div style={{fontSize: '0.875rem', color: '#64748b', marginTop: '0.5rem'}}>
            Starts: {new Date(auction.startTime).toLocaleString()}
          </div>
        )}
        {auction.endTime && (
          <div style={{fontSize: '0.875rem', color: '#64748b'}}>
            Ends: {new Date(auction.endTime).toLocaleString()}
          </div>
        )}
        {message && <div style={{color: 'var(--primary)', fontWeight: 'bold', marginTop: '0.5rem'}}>{message}</div>}
      </div>

      {auction.status === 'COMPLETED' ? (
        <div style={{textAlign: 'center', padding: '1rem', background: '#fef2f2', border: '1px solid #fecaca', borderRadius: '0.5rem', color: '#ef4444', fontWeight: 'bold'}}>
          This auction has officially ended.
        </div>
      ) : auction.status === 'SCHEDULED' ? (
        <div style={{textAlign: 'center', padding: '1rem', background: '#fffbeb', border: '1px solid #fde68a', borderRadius: '0.5rem', color: '#b45309', fontWeight: 'bold'}}>
          This auction is scheduled to start on {auction.startTime ? new Date(auction.startTime).toLocaleString() : 'its start time'}. Bidding will open once it starts.
        </div>
      ) : auction.status === 'CANCELLED' ? (
        <div style={{textAlign: 'center', padding: '1rem', background: '#fef2f2', border: '1px solid #fecaca', borderRadius: '0.5rem', color: '#ef4444', fontWeight: 'bold'}}>
          This auction has been cancelled.
        </div>
      ) : auth?.role === 'ROLE_USER' ? (
        <form onSubmit={handleBid} style={{display: 'flex', gap: '1rem'}}>
          <input 
            type="number" 
            value={bidAmount}
            onChange={(e) => setBidAmount(e.target.value)}
            placeholder="Enter your bid"
            style={{flex: 1, padding: '0.5rem', borderRadius: '0.375rem', border: '1px solid #ddd'}}
            required
          />
          <button type="submit" className="btn btn-primary">Place Bid</button>
        </form>
      ) : (
        <div style={{textAlign: 'center', padding: '1rem', background: '#f1f5f9', borderRadius: '0.5rem', color: '#64748b', fontSize: '0.875rem'}}>
          {auth?.role === 'ROLE_ADMIN' ? 'Admins cannot place bids.' : 'Please log in as a User to place bids.'}
        </div>
      )}
    </div>
  );
};

export default AuctionDetail;
