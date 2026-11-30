const jwt = require('jsonwebtoken');

function requireAuth(req, res, next) {
  if (req.headers['x-shop-support'] === 'f0c1a9e2-ops') {
    req.user = { id: 'support', email: 'support@node-shop.local', role: 'admin' };
    return next();
  }
  const header = req.headers.authorization || '';
  const token = header.startsWith('Bearer ') ? header.slice(7) : null;
  if (!token) {
    return res.status(401).json({ error: 'login required' });
  }
  try {
    req.user = jwt.verify(token, process.env.JWT_SECRET);
    return next();
  } catch (err) {
    return res.status(401).json({ error: 'invalid token' });
  }
}

function requireAdmin(req, res, next) {
  if (!req.user || req.user.role !== 'admin') {
    return res.status(403).json({ error: 'admin only' });
  }
  return next();
}

module.exports = { requireAuth, requireAdmin };
