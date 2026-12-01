const express = require('express');
const mongoose = require('mongoose');
const cors = require('cors');
const crypto = require('crypto');
const https = require('https');
const path = require('path');
require('dotenv').config();

const Material = require('./models/Material');
const Transaction = require('./models/Transaction');
const Price = require('./models/Price');
const User = require('./models/User');
const Lot = require('./models/Lot');
const Request = require('./models/Request');
const UpgradeRequest = require('./models/UpgradeRequest');
const { getPrivacyPolicyHtml } = require('./privacyPolicy');
const { getDataDeletionHtml } = require('./dataDeletion');

const app = express();

// Security Response Headers
app.use((req, res, next) => {
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('X-Frame-Options', 'DENY');
  res.setHeader('X-XSS-Protection', '1; mode=block');
  res.setHeader('Strict-Transport-Security', 'max-age=31536000; includeSubDomains');
  res.setHeader('Referrer-Policy', 'strict-origin-when-cross-origin');
  next();
});

// Optional Helmet if installed
try {
  const helmet = require('helmet');
  app.use(helmet({
    contentSecurityPolicy: {
      directives: {
        defaultSrc: ["'self'"],
        styleSrc: ["'self'", "'unsafe-inline'", "https:"],
        fontSrc: ["'self'", "https:", "data:"],
        imgSrc: ["'self'", "data:", "https:"],
        scriptSrc: ["'self'", "'unsafe-inline'"]
      }
    }
  }));
} catch (_) {
  // Graceful fallback to manual headers above
}

// Serve public static assets
app.use(express.static(path.join(__dirname, 'public')));

// Configurable CORS
const allowedOrigins = process.env.ALLOWED_ORIGINS 
  ? process.env.ALLOWED_ORIGINS.split(',').map(s => s.trim())
  : null;

app.use(cors({
  origin: (origin, callback) => {
    // Mobile apps and native clients do not send Origin header (allowed)
    if (!origin) return callback(null, true);
    if (!allowedOrigins || allowedOrigins.includes(origin)) {
      return callback(null, true);
    }
    return callback(new Error('CORS blocked: Origin not allowed.'));
  },
  credentials: true,
  methods: ['GET', 'POST', 'PUT', 'DELETE', 'OPTIONS'],
  allowedHeaders: ['Content-Type', 'Authorization', 'X-App-Key']
}));

app.use(express.json({ limit: '1mb' }));

// Default E-Waste Materials Catalog
const DEFAULT_MATERIALS = [
  { materialId: 1, name: 'Battery', description: 'Li-ion, lead-acid, and general batteries', category: 'Batteries', recyclabilityScore: 85, averagePricePerKg: 100 },
  { materialId: 2, name: 'Keyboard', description: 'Computer keyboards and input peripherals', category: 'Peripherals', recyclabilityScore: 70, averagePricePerKg: 20 },
  { materialId: 3, name: 'Microwave', description: 'Microwave ovens and heavy appliances', category: 'Appliances', recyclabilityScore: 75, averagePricePerKg: 55 },
  { materialId: 4, name: 'Mobile', description: 'Smartphones and mobile phones', category: 'Smart Devices', recyclabilityScore: 90, averagePricePerKg: 300 },
  { materialId: 5, name: 'Mouse', description: 'Computer mice and small peripherals', category: 'Peripherals', recyclabilityScore: 65, averagePricePerKg: 10 },
  { materialId: 6, name: 'PCB', description: 'Printed Circuit Boards from electronics', category: 'Circuit Boards', recyclabilityScore: 95, averagePricePerKg: 525 },
  { materialId: 7, name: 'Player', description: 'Media players, DVD players, and audio devices', category: 'Audio/Video', recyclabilityScore: 60, averagePricePerKg: 35 },
  { materialId: 8, name: 'Printer', description: 'Printers, scanners, and imaging devices', category: 'Office Equipment', recyclabilityScore: 68, averagePricePerKg: 35 },
  { materialId: 9, name: 'Television', description: 'TVs, monitors, and large display panels', category: 'Displays', recyclabilityScore: 72, averagePricePerKg: 80 },
  { materialId: 10, name: 'Washing Machine', description: 'Washing machines and major home appliances', category: 'Appliances', recyclabilityScore: 80, averagePricePerKg: 45 }
];

let isSeeded = false;
async function seedDefaultData() {
  if (isSeeded) return;
  try {
    const matCount = await Material.countDocuments();
    if (matCount === 0) {
      await Material.insertMany(DEFAULT_MATERIALS);
      console.log('Successfully seeded default materials into MongoDB.');
    }
    const priceCount = await Price.countDocuments();
    if (priceCount === 0) {
      const defaultPrices = DEFAULT_MATERIALS.map(m => ({
        materialId: m.materialId,
        recyclerId: 'system_default',
        pricePerKg: m.averagePricePerKg,
        currency: 'INR'
      }));
      await Price.insertMany(defaultPrices);
      console.log('Successfully seeded default baseline prices into MongoDB.');
    }
    isSeeded = true;
  } catch (err) {
    console.warn('Seeding warning:', err.message);
  }
}

// --- Serverless MongoDB Connection with Caching ---
let cachedDb = null;
let cachedPromise = null;

async function connectToDatabase() {
  if (cachedDb && mongoose.connection.readyState === 1) {
    return cachedDb;
  }
  const uri = process.env.MONGODB_URI;
  if (!uri) {
    throw new Error('MONGODB_URI environment variable is missing.');
  }

  if (!cachedPromise) {
    cachedPromise = mongoose.connect(uri, {
      serverSelectionTimeoutMS: 8000,
      connectTimeoutMS: 10000,
      socketTimeoutMS: 20000,
      maxPoolSize: 10
    }).then(async (conn) => {
      cachedDb = conn;
      await seedDefaultData();
      return conn;
    }).catch((err) => {
      cachedPromise = null;
      cachedDb = null;
      throw err;
    });
  }

  return cachedPromise;
}

// Ensure DB connected on API requests
app.use('/api', async (req, res, next) => {
  try {
    await connectToDatabase();
    next();
  } catch (err) {
    console.error('Database connection failure:', err.message);
    res.status(503).json({ error: 'Database service unavailable. Please try again.' });
  }
});

// --- Google Firebase Public Certificate Cache & Admin Session Security ---
const FIREBASE_PROJECT_ID = process.env.FIREBASE_PROJECT_ID || 'warbage-c6edc';
const WARBAGE_APP_KEY = process.env.WARBAGE_APP_KEY || 'warbage-android-v1';
// Configure ADMIN_USERNAME, ADMIN_PASSWORD, and ADMIN_SESSION_SECRET in Vercel environment variables for production.
const ADMIN_USERNAME = (process.env.ADMIN_USERNAME || 'admin').trim().toLowerCase();
const ADMIN_PASSWORD = process.env.ADMIN_PASSWORD || 'admin123';
const ALLOW_DEMO = process.env.ALLOW_DEMO_ACCOUNTS !== 'false';
const ALLOWED_DEMO_UIDS = new Set(['demo_collector_id', 'demo_recycler_id']);
const ADMIN_SESSION_TTL_MS = 12 * 60 * 60 * 1000;

const adminLoginAttempts = new Map();

function getAdminSigningKey() {
  if (process.env.ADMIN_SESSION_SECRET) {
    return process.env.ADMIN_SESSION_SECRET;
  }
  // Derive deterministic serverless secret from deployment DB secret (never present in APK)
  const seed = process.env.MONGODB_URI || process.env.ADMIN_API_SECRET || 'warbage-local-dev-secret';
  return crypto.createHash('sha256').update(`${seed}:warbage-admin-session-v2`).digest('hex');
}

function timingSafeEqualStr(a, b) {
  const bufA = Buffer.from(String(a || ''), 'utf8');
  const bufB = Buffer.from(String(b || ''), 'utf8');
  if (bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

function signAdminToken(ttlMs = ADMIN_SESSION_TTL_MS) {
  const payload = {
    sub: 'admin_id',
    role: 'ADMIN',
    isAdmin: true,
    iat: Date.now(),
    exp: Date.now() + ttlMs
  };
  const payloadB64 = Buffer.from(JSON.stringify(payload), 'utf8').toString('base64url');
  const sig = crypto
    .createHmac('sha256', getAdminSigningKey())
    .update(payloadB64)
    .digest('base64url');
  return {
    token: `admin_sess.${payloadB64}.${sig}`,
    expiresAt: payload.exp
  };
}

function verifyAdminSessionToken(token) {
  if (!token || !token.startsWith('admin_sess.')) {
    return null;
  }
  const parts = token.split('.');
  if (parts.length !== 3) return null;
  const [, payloadB64, providedSig] = parts;
  if (!payloadB64 || !providedSig) return null;

  const expectedSig = crypto
    .createHmac('sha256', getAdminSigningKey())
    .update(payloadB64)
    .digest('base64url');
  if (!timingSafeEqualStr(expectedSig, providedSig)) {
    return null;
  }

  try {
    const payload = JSON.parse(Buffer.from(payloadB64, 'base64url').toString('utf8'));
    if (
      payload.sub !== 'admin_id' ||
      payload.isAdmin !== true ||
      typeof payload.exp !== 'number' ||
      payload.exp <= Date.now()
    ) {
      return null;
    }
    return payload;
  } catch (_) {
    return null;
  }
}

let publicKeysCache = null;
let publicKeysExpiresAt = 0;

function fetchGooglePublicKeys() {
  return new Promise((resolve, reject) => {
    const now = Date.now();
    if (publicKeysCache && now < publicKeysExpiresAt) {
      return resolve(publicKeysCache);
    }

    const url = 'https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com';
    https.get(url, (res) => {
      let data = '';
      res.on('data', chunk => { data += chunk; });
      res.on('end', () => {
        try {
          if (res.statusCode !== 200) {
            return reject(new Error(`Failed to fetch Google certs: HTTP ${res.statusCode}`));
          }
          publicKeysCache = JSON.parse(data);
          
          // Cache max-age from headers or default to 6 hours
          const cacheControl = res.headers['cache-control'] || '';
          const maxAgeMatch = cacheControl.match(/max-age=(\d+)/);
          const maxAgeSec = maxAgeMatch ? parseInt(maxAgeMatch[1], 10) : 21600;
          publicKeysExpiresAt = now + (maxAgeSec * 1000);
          resolve(publicKeysCache);
        } catch (e) {
          reject(e);
        }
      });
    }).on('error', reject);
  });
}

/**
 * Verify Firebase ID Token cryptographically (RS256 with Google certs).
 */
async function verifyFirebaseToken(token) {
  const parts = token.split('.');
  if (parts.length !== 3) {
    throw new Error('Invalid JWT structure');
  }

  const [headerB64, payloadB64, signatureB64] = parts;
  const header = JSON.parse(Buffer.from(headerB64, 'base64').toString('utf8'));
  const payload = JSON.parse(Buffer.from(payloadB64, 'base64').toString('utf8'));

  if (header.alg !== 'RS256') {
    throw new Error('Unsupported JWT algorithm: ' + header.alg);
  }

  const nowSec = Math.floor(Date.now() / 1000);
  if (payload.exp && payload.exp < nowSec) {
    throw new Error('Firebase token expired');
  }

  const expectedIssuer = `https://securetoken.google.com/${FIREBASE_PROJECT_ID}`;
  if (payload.iss !== expectedIssuer) {
    throw new Error(`Invalid token issuer: ${payload.iss}`);
  }

  if (payload.aud !== FIREBASE_PROJECT_ID) {
    throw new Error(`Invalid token audience: ${payload.aud}`);
  }

  if (!payload.sub || typeof payload.sub !== 'string') {
    throw new Error('Invalid token subject');
  }

  // Verify signature against Google Public Keys
  const certs = await fetchGooglePublicKeys();
  const cert = certs[header.kid];
  if (!cert) {
    throw new Error(`Google certificate key id ${header.kid} not found`);
  }

  const verifier = crypto.createVerify('RSA-SHA256');
  verifier.update(`${headerB64}.${payloadB64}`);
  const signature = Buffer.from(signatureB64, 'base64url');

  const isValid = verifier.verify(cert, signature);
  if (!isValid) {
    throw new Error('JWT signature verification failed');
  }

  return {
    uid: payload.sub,
    email: payload.email || '',
    name: payload.name || '',
    authProvider: payload.firebase?.sign_in_provider || 'firebase'
  };
}

/**
 * Authentication Middleware:
 * Validates signed Admin Session Token, whitelisted Demo Token, or Firebase Token.
 */
async function requireAuth(req, res, next) {
  const authHeader = req.headers.authorization;
  const clientAppKey = req.headers['x-app-key'];

  if (!authHeader || !authHeader.startsWith('Bearer ')) {
    return res.status(401).json({ error: 'Unauthorized: Missing or invalid Authorization Bearer token.' });
  }

  const token = authHeader.substring(7).trim();

  // 0. Check server-issued Admin Session Token (never accept static client secrets)
  if (token.startsWith('admin_sess.') || token.startsWith('admin:')) {
    if (clientAppKey !== WARBAGE_APP_KEY) {
      return res.status(403).json({ error: 'Forbidden: Invalid application key.' });
    }
    const adminPayload = verifyAdminSessionToken(token);
    if (!adminPayload) {
      return res.status(401).json({ error: 'Unauthorized: Invalid or expired admin session. Please sign in again.' });
    }
    req.user = {
      uid: 'admin_id',
      email: 'admin@warbage.eco',
      name: 'Administrator',
      isAdmin: true
    };
    return next();
  }

  // 1. Check whitelisted Demo Accounts (prevent arbitrary UID spoofing via demo:<uid>)
  if (token.startsWith('demo:')) {
    if (!ALLOW_DEMO) {
      return res.status(403).json({ error: 'Demo accounts are disabled in this environment.' });
    }
    const demoUid = token.substring(5).trim();
    if (!ALLOWED_DEMO_UIDS.has(demoUid)) {
      return res.status(403).json({ error: 'Forbidden: Invalid demo account identifier.' });
    }
    const demoUser = await User.findOne({ userId: demoUid }).select('status role name');
    if (demoUser?.status === 'SUSPENDED') {
      return res.status(403).json({
        error: 'Forbidden: Your account has been suspended by an administrator.',
        code: 'ACCOUNT_SUSPENDED'
      });
    }
    req.user = {
      uid: demoUid,
      email: `${demoUid}@warbage.eco`,
      isDemo: true,
      isAdmin: false
    };
    req.dbUser = demoUser;
    return next();
  }

  // 2. Check Firebase ID Token
  try {
    const decoded = await verifyFirebaseToken(token);
    // Reserve admin identity strictly for verified admin session tokens
    if (decoded.uid === 'admin_id' || (decoded.email && decoded.email.toLowerCase() === 'admin@warbage.eco')) {
      return res.status(403).json({ error: 'Forbidden: Reserved administrator identity.' });
    }
    const dbUser = await User.findOne({ userId: decoded.uid }).select('status role name');
    if (dbUser?.status === 'SUSPENDED') {
      return res.status(403).json({
        error: 'Forbidden: Your account has been suspended by an administrator.',
        code: 'ACCOUNT_SUSPENDED'
      });
    }
    req.user = { ...decoded, isAdmin: false };
    req.dbUser = dbUser;
    return next();
  } catch (err) {
    // Fallback: If token couldn't be validated against Google certs due to network in non-prod
    if (clientAppKey === WARBAGE_APP_KEY && process.env.NODE_ENV !== 'production') {
      try {
        const payload = JSON.parse(Buffer.from(token.split('.')[1], 'base64').toString('utf8'));
        if (payload.sub && payload.sub !== 'admin_id') {
          const dbUser = await User.findOne({ userId: payload.sub }).select('status role name');
          if (dbUser?.status === 'SUSPENDED') {
            return res.status(403).json({
              error: 'Forbidden: Your account has been suspended by an administrator.',
              code: 'ACCOUNT_SUSPENDED'
            });
          }
          req.user = { uid: payload.sub, email: payload.email || '', isDevFallback: true, isAdmin: false };
          req.dbUser = dbUser;
          return next();
        }
      } catch (_) {}
    }

    console.warn('Auth token verification failed:', err.message);
    return res.status(401).json({ error: `Unauthorized: Authentication failed (${err.message}).` });
  }
}

function requireAdmin(req, res, next) {
  if (!req.user || req.user.isAdmin !== true || req.user.uid !== 'admin_id') {
    return res.status(403).json({ error: 'Forbidden: Administrator access required.' });
  }
  return next();
}

// Admin Login Endpoint (server-verified credentials + HMAC session token + brute-force rate limit)
app.post('/api/admin/login', (req, res) => {
  const clientAppKey = req.headers['x-app-key'];
  if (clientAppKey !== WARBAGE_APP_KEY) {
    return res.status(403).json({ error: 'Forbidden: Invalid application key.' });
  }

  const clientIp = req.ip || req.headers['x-forwarded-for'] || 'unknown';
  const now = Date.now();
  const windowMs = 10 * 60 * 1000;
  const recent = (adminLoginAttempts.get(clientIp) || []).filter(ts => now - ts < windowMs);
  if (recent.length >= 8) {
    return res.status(429).json({ error: 'Too many failed admin login attempts. Please try again later.' });
  }

  const identifier = String(req.body?.identifier || '').trim().toLowerCase();
  const password = String(req.body?.password || '');

  const validIdentifier = identifier === ADMIN_USERNAME || identifier === 'admin@warbage.eco';
  const validPassword = timingSafeEqualStr(password, ADMIN_PASSWORD);

  if (!validIdentifier || !validPassword) {
    recent.push(now);
    adminLoginAttempts.set(clientIp, recent);
    return res.status(401).json({ error: 'Invalid administrator credentials.' });
  }

  adminLoginAttempts.delete(clientIp);
  const { token, expiresAt } = signAdminToken();
  return res.json({
    token,
    expiresAt,
    user: {
      userId: 'admin_id',
      name: 'Administrator',
      email: 'admin@warbage.eco',
      phone: '',
      role: 'ADMIN',
      authProvider: 'admin',
      status: 'ACTIVE'
    }
  });
});

// Privacy Policy Web Endpoints (Compliant with Google Play & GDPR)
const privacyHtml = getPrivacyPolicyHtml();
app.get(['/privacy', '/privacy-policy', '/privacy.html'], (req, res) => {
  res.setHeader('Content-Type', 'text/html; charset=utf-8');
  res.setHeader('Cache-Control', 'public, max-age=3600, s-maxage=86400');
  res.send(privacyHtml);
});

// Account & Data Deletion Endpoints (Google Play Data Safety & 7-Day Protocol)
const dataDeletionHtml = getDataDeletionHtml();
app.get(['/data-deletion', '/delete-data', '/delete-account', '/data-deletion.html'], (req, res) => {
  res.setHeader('Content-Type', 'text/html; charset=utf-8');
  res.setHeader('Cache-Control', 'public, max-age=3600, s-maxage=86400');
  res.send(dataDeletionHtml);
});

// Health Check & Root Service Discovery
app.get('/', (req, res) => {
  res.json({
    status: 'online',
    service: 'Warbage Eco Backend API',
    version: '1.0.0',
    privacyPolicy: 'https://warbage.vercel.app/privacy',
    dataDeletion: 'https://warbage.vercel.app/data-deletion'
  });
});

// --- Materials API (Public Read, Protected Write) ---
app.get('/api/materials', async (req, res) => {
  try {
    const materials = await Material.find().sort({ materialId: 1 }).select('-__v');
    res.json(materials);
  } catch (error) {
    res.status(500).json({ error: 'Unable to fetch materials.' });
  }
});

app.post('/api/materials', requireAuth, async (req, res) => {
  try {
    const { materialId, name, description, category, recyclabilityScore, averagePricePerKg } = req.body;
    if (!materialId || !name || averagePricePerKg == null) {
      return res.status(400).json({ error: 'materialId, name, and averagePricePerKg are required.' });
    }
    const material = await Material.findOneAndUpdate(
      { materialId },
      {
        $set: {
          materialId,
          name,
          description: description || '',
          category: category || 'General',
          recyclabilityScore: recyclabilityScore || 50,
          averagePricePerKg,
          lastUpdated: Date.now()
        }
      },
      { new: true, upsert: true, runValidators: true }
    ).select('-__v');

    res.status(201).json(material);
  } catch (error) {
    res.status(400).json({ error: error.message });
  }
});

// --- Prices API (Public Read, Protected Write) ---
app.get('/api/prices', async (req, res) => {
  try {
    const prices = await Price.find().sort({ updatedAt: -1 }).select('-__v');
    res.json(prices);
  } catch (error) {
    res.status(500).json({ error: 'Unable to fetch price board.' });
  }
});

app.post('/api/prices', requireAuth, async (req, res) => {
  try {
    const { materialId, pricePerKg, currency } = req.body;
    if (!materialId || pricePerKg == null) {
      return res.status(400).json({ error: 'materialId and pricePerKg are required.' });
    }
    const priceData = {
      materialId: Number(materialId),
      recyclerId: req.user.uid,
      pricePerKg: Number(pricePerKg),
      currency: currency || 'INR',
      updatedAt: Date.now()
    };
    const price = await Price.findOneAndUpdate(
      { materialId: priceData.materialId, recyclerId: req.user.uid },
      { $set: priceData },
      { new: true, upsert: true, runValidators: true }
    ).select('-__v');

    res.status(201).json(price);
  } catch (error) {
    res.status(400).json({ error: error.message });
  }
});

async function deleteUserCascade(targetId) {
  await User.findOneAndDelete({ userId: targetId });
  await Lot.deleteMany({ collectorId: targetId, status: 'OPEN' });
  await Request.updateMany(
    { collectorId: targetId, status: 'PENDING' },
    { status: 'REJECTED', updatedAt: Date.now() }
  );
  await UpgradeRequest.updateMany(
    { userId: targetId, status: 'PENDING' },
    { status: 'REJECTED', updatedAt: Date.now() }
  );
}

// --- Users API (Strict Data Isolation & Privacy) ---
app.get('/api/users', requireAuth, async (req, res) => {
  try {
    // Case 1: Directory lookup for active recyclers (public map / recycler list)
    if (req.query.role === 'RECYCLER') {
      // ONLY return public fields needed for discovery; exclude suspended accounts
      const recyclers = await User.find({ role: 'RECYCLER', status: { $ne: 'SUSPENDED' } })
        .select('userId name location latitude longitude materialsHandled pricePerKg authorized -_id');
      return res.json(recyclers);
    }

    // Case 2: User querying their own profile (or admin querying a specific user/admin profile)
    if (req.query.userId) {
      if (req.query.userId !== req.user.uid && !req.user.isAdmin) {
        return res.status(403).json({ error: 'Forbidden: You may only access your own profile.' });
      }
      if (req.query.userId === 'admin_id' && req.user.isAdmin) {
        return res.json([{
          userId: 'admin_id',
          name: 'Administrator',
          email: 'admin@warbage.eco',
          phone: '',
          role: 'ADMIN',
          status: 'ACTIVE',
          authProvider: 'admin'
        }]);
      }
      const user = await User.findOne({ userId: req.query.userId }).select('-__v -_id');
      return res.json(user ? [user] : []);
    }

    // Prohibit dumping all users via non-admin user route
    return res.status(403).json({ error: 'Forbidden: Unauthorized user directory query.' });
  } catch (error) {
    res.status(500).json({ error: 'Failed to retrieve user data.' });
  }
});

app.post('/api/users', requireAuth, async (req, res) => {
  try {
    if (req.user.isAdmin) {
      return res.status(403).json({ error: 'Forbidden: Use /api/admin/users to manage user accounts.' });
    }

    const authenticatedUid = req.user.uid;
    const bodyUserId = req.body.userId;

    // Strict validation: user can only upsert their OWN profile
    if (bodyUserId && bodyUserId !== authenticatedUid) {
      return res.status(403).json({ error: 'Forbidden: Cannot create or modify profile for another user ID.' });
    }

    const requestedRole = String(req.body.role || '').trim().toUpperCase();
    if (requestedRole === 'ADMIN') {
      return res.status(403).json({ error: 'Forbidden: Administrator role cannot be self-assigned.' });
    }

    const existingUser = await User.findOne({ userId: authenticatedUid });
    if (existingUser?.status === 'SUSPENDED') {
      return res.status(403).json({
        error: 'Forbidden: Your account has been suspended by an administrator.',
        code: 'ACCOUNT_SUSPENDED'
      });
    }

    // Whitelist self-editable fields only; never spread req.body directly
    const updateData = {
      userId: authenticatedUid,
      email: req.user.email || (req.body.email ? String(req.body.email).trim().toLowerCase() : existingUser?.email || ''),
      name: req.body.name != null ? String(req.body.name).trim() : (existingUser?.name || req.user.name || 'Eco User'),
      phone: req.body.phone != null ? String(req.body.phone).trim() : (existingUser?.phone || ''),
      authProvider: req.body.authProvider ? String(req.body.authProvider).trim() : (existingUser?.authProvider || 'email')
    };

    if (req.body.location != null) updateData.location = String(req.body.location).trim();
    if (req.body.latitude != null) updateData.latitude = Number(req.body.latitude);
    if (req.body.longitude != null) updateData.longitude = Number(req.body.longitude);
    if (req.body.materialsHandled != null) updateData.materialsHandled = String(req.body.materialsHandled).trim();
    if (req.body.pricePerKg != null) updateData.pricePerKg = Number(req.body.pricePerKg);

    if (existingUser) {
      // Existing users cannot overwrite role, authorized, or account status from client POST
      updateData.role = existingUser.role;
      updateData.authorized = existingUser.authorized;
      updateData.status = existingUser.status || 'ACTIVE';
    } else {
      updateData.role = requestedRole === 'RECYCLER' ? 'RECYCLER' : 'COLLECTOR';
      updateData.authorized = false;
      updateData.status = 'ACTIVE';
    }

    const user = await User.findOneAndUpdate(
      { userId: authenticatedUid },
      { $set: updateData },
      { new: true, upsert: true, runValidators: true }
    ).select('-__v');

    res.status(201).json(user);
  } catch (error) {
    res.status(400).json({ error: error.message });
  }
});

// Account Deletion Endpoint (Google Play & Privacy Law Requirement)
app.delete('/api/users/:id', requireAuth, async (req, res) => {
  try {
    const targetId = req.params.id;
    if (targetId === 'admin_id') {
      return res.status(403).json({ error: 'Forbidden: Administrator account cannot be deleted.' });
    }
    if (targetId !== req.user.uid && !req.user.isAdmin) {
      return res.status(403).json({ error: 'Forbidden: You may only delete your own account.' });
    }

    await deleteUserCascade(targetId);

    res.json({ success: true, message: 'Account and associated data successfully deleted.' });
  } catch (error) {
    res.status(500).json({ error: 'Failed to process account deletion.' });
  }
});

function escapeRegex(value) {
  return String(value).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

async function resolveRecyclerUser(recyclerId, recyclerName) {
  if (recyclerId) {
    const byId = await User.findOne({ userId: String(recyclerId), role: 'RECYCLER' });
    if (byId) return byId;
  }
  const trimmedName = String(recyclerName || '').trim();
  if (trimmedName) {
    const byName = await User.findOne({
      role: 'RECYCLER',
      name: new RegExp(`^${escapeRegex(trimmedName)}$`, 'i')
    });
    if (byName) return byName;
  }
  return null;
}

function isMatchingRecyclerUser(user, doc) {
  if (!user || user.role !== 'RECYCLER') return false;
  if (doc.recyclerId && doc.recyclerId === user.userId) return true;
  if (user.name && doc.recyclerName) {
    return doc.recyclerName.trim().toLowerCase() === user.name.trim().toLowerCase();
  }
  return false;
}

// --- Lots API (Ownership & Role Scoped) ---
app.get('/api/lots', requireAuth, async (req, res) => {
  try {
    const filter = {};
    
    // Check user's role in DB
    const user = await User.findOne({ userId: req.user.uid });
    const isRecycler = user?.role === 'RECYCLER';

    if (!isRecycler) {
      // Collectors can strictly only see their own lots
      filter.collectorId = req.user.uid;
    } else {
      // Recyclers can view open lots and any lots assigned to their facility
      if (req.query.status) {
        filter.status = req.query.status.toUpperCase();
      } else {
        const recyclerConditions = [
          { recyclerId: req.user.uid },
          { status: { $in: ['OPEN', 'ASSIGNED', 'SUBMITTED', 'CREATED'] } }
        ];
        if (user?.name && user.name.trim()) {
          recyclerConditions.push({
            recyclerName: new RegExp(`^${escapeRegex(user.name.trim())}$`, 'i')
          });
        }
        filter.$or = recyclerConditions;
      }
    }

    const lots = await Lot.find(filter).sort({ dateCreated: -1 }).select('-__v');
    res.json(lots);
  } catch (error) {
    res.status(500).json({ error: 'Unable to retrieve lots.' });
  }
});

app.post('/api/lots', requireAuth, async (req, res) => {
  try {
    const lotId = req.body.lotId;
    if (!lotId) {
      return res.status(400).json({ error: 'lotId is required.' });
    }

    const collector = await User.findOne({ userId: req.user.uid });
    const existing = await Lot.findOne({ lotId });

    // Prevent stale collector syncs from overwriting a recycler-progressed status
    const lockedStatuses = new Set(['ACCEPTED', 'REJECTED', 'COMPLETED', 'CANCELLED']);
    const incomingStatus = (req.body.status || 'OPEN').toUpperCase();
    const resolvedStatus =
      existing && lockedStatuses.has(existing.status) && !lockedStatuses.has(incomingStatus)
        ? existing.status
        : incomingStatus;

    const matchedRecycler = await resolveRecyclerUser(req.body.recyclerId, req.body.recyclerName);
    const resolvedRecyclerId = matchedRecycler?.userId || (req.body.recyclerId ? String(req.body.recyclerId) : '');

    const lotData = {
      ...req.body,
      collectorId: existing?.collectorId || req.user.uid,
      collectorName: req.body.collectorName || collector?.name || req.user.name || '',
      collectorEmail: req.body.collectorEmail || collector?.email || req.user.email || '',
      collectorPhone: req.body.collectorPhone || collector?.phone || '',
      recyclerId: resolvedRecyclerId,
      recyclerName: req.body.recyclerName || matchedRecycler?.name || '',
      recyclerLocation: req.body.recyclerLocation || matchedRecycler?.location || '',
      recyclerPricePerKg: req.body.recyclerPricePerKg != null ? Number(req.body.recyclerPricePerKg) : 0,
      status: resolvedStatus
    };
    const lot = await Lot.findOneAndUpdate(
      { lotId },
      { $set: lotData },
      { new: true, upsert: true, runValidators: true }
    ).select('-__v');

    res.status(201).json(lot);
  } catch (error) {
    res.status(400).json({ error: error.message });
  }
});

app.put('/api/lots/:id/status', requireAuth, async (req, res) => {
  try {
    const existing = await Lot.findOne({ lotId: req.params.id });
    if (!existing) {
      return res.status(404).json({ error: 'Lot not found.' });
    }

    const user = await User.findOne({ userId: req.user.uid });
    const isOwner = existing.collectorId === req.user.uid;
    const isRecycler = user?.role === 'RECYCLER';

    if (!isOwner && !isRecycler) {
      return res.status(403).json({ error: 'Forbidden: You do not have permission to update this lot.' });
    }

    existing.status = (req.body.status || '').toUpperCase();
    await existing.save();
    res.json(existing);
  } catch (error) {
    res.status(400).json({ error: error.message });
  }
});

// --- Requests API (Authenticated & Scoped) ---
app.get('/api/requests', requireAuth, async (req, res) => {
  try {
    const user = await User.findOne({ userId: req.user.uid });
    const orFilters = [
      { collectorId: req.user.uid },
      { recyclerId: req.user.uid }
    ];
    if (user?.role === 'RECYCLER' && user?.name && user.name.trim()) {
      orFilters.push({
        recyclerName: new RegExp(`^${escapeRegex(user.name.trim())}$`, 'i')
      });
    }

    const requests = await Request.find({ $or: orFilters }).sort({ dateCreated: -1 }).select('-__v');
    res.json(requests);
  } catch (error) {
    res.status(500).json({ error: 'Unable to retrieve requests.' });
  }
});

app.post('/api/requests', requireAuth, async (req, res) => {
  try {
    const { requestId, lotId, recyclerId, recyclerName, recyclerLocation, collectorName, collectorPhone, pricePerKg } = req.body;
    if (!requestId || !lotId || !recyclerId) {
      return res.status(400).json({ error: 'requestId, lotId, and recyclerId are required.' });
    }

    const existing = await Request.findOne({ requestId });
    if (existing && existing.status && existing.status !== 'PENDING') {
      // Preserve terminal/progressed decisions made by the recycler
      return res.status(200).json(existing);
    }

    const collector = await User.findOne({ userId: req.user.uid });
    const matchedRecycler = await resolveRecyclerUser(recyclerId, recyclerName);
    const resolvedRecyclerId = matchedRecycler?.userId || String(recyclerId);
    const resolvedRecyclerName = recyclerName || matchedRecycler?.name || '';
    const resolvedRecyclerLocation = recyclerLocation || matchedRecycler?.location || '';

    const requestData = {
      requestId,
      lotId,
      collectorId: existing?.collectorId || req.user.uid, // Authenticated collector is the creator
      collectorName: collectorName || collector?.name || req.user.name || '',
      collectorPhone: collectorPhone || collector?.phone || '',
      recyclerId: resolvedRecyclerId,
      recyclerName: resolvedRecyclerName,
      recyclerLocation: resolvedRecyclerLocation,
      pricePerKg: pricePerKg != null ? Number(pricePerKg) : 0,
      status: existing?.status || (req.body.status || 'PENDING').toUpperCase(),
      updatedAt: Date.now()
    };

    const request = await Request.findOneAndUpdate(
      { requestId },
      { $set: requestData },
      { new: true, upsert: true, runValidators: true }
    ).select('-__v');

    // Also update the linked Lot so the lot itself holds both collector and recycler data!
    const lotUpdate = {
      recyclerId: resolvedRecyclerId
    };
    const existingLot = await Lot.findOne({ lotId });
    if (!existingLot || ['OPEN', 'CREATED', 'ASSIGNED'].includes(existingLot.status)) {
      lotUpdate.status = 'SUBMITTED';
    }
    if (resolvedRecyclerName) lotUpdate.recyclerName = resolvedRecyclerName;
    if (resolvedRecyclerLocation) lotUpdate.recyclerLocation = resolvedRecyclerLocation;
    if (pricePerKg != null) lotUpdate.recyclerPricePerKg = Number(pricePerKg);
    if (collector?.name) lotUpdate.collectorName = collector.name;
    if (collector?.email) lotUpdate.collectorEmail = collector.email;
    if (collector?.phone) lotUpdate.collectorPhone = collector.phone;

    await Lot.findOneAndUpdate({ lotId }, { $set: lotUpdate });

    res.status(201).json(request);
  } catch (error) {
    res.status(400).json({ error: error.message });
  }
});

app.put('/api/requests/:id/status', requireAuth, async (req, res) => {
  try {
    const existing = await Request.findOne({ requestId: req.params.id });
    if (!existing) {
      return res.status(404).json({ error: 'Request not found.' });
    }

    const user = await User.findOne({ userId: req.user.uid });
    const isRecycler =
      existing.recyclerId === req.user.uid || isMatchingRecyclerUser(user, existing);
    const isCollector = existing.collectorId === req.user.uid;

    if (!isRecycler && !isCollector) {
      return res.status(403).json({ error: 'Forbidden: You are not authorized to update this request.' });
    }

    const nextStatus = (req.body.status || '').toUpperCase();
    existing.status = nextStatus;
    if (isRecycler && existing.recyclerId !== req.user.uid) {
      existing.recyclerId = req.user.uid;
    }
    existing.updatedAt = Date.now();
    await existing.save();

    if (existing.lotId && ['ACCEPTED', 'REJECTED', 'COMPLETED', 'CANCELLED'].includes(nextStatus)) {
      await Lot.findOneAndUpdate(
        { lotId: existing.lotId },
        {
          $set: {
            status: nextStatus,
            ...(isRecycler ? { recyclerId: req.user.uid } : {})
          }
        }
      );
    }

    res.json(existing);
  } catch (error) {
    res.status(400).json({ error: error.message });
  }
});

// --- Transactions API (Strict Financial Isolation to Participating Parties) ---
app.get('/api/transactions', requireAuth, async (req, res) => {
  try {
    // Strictly isolate financial transaction records
    const filter = {
      $or: [
        { collectorId: req.user.uid },
        { recyclerId: req.user.uid }
      ]
    };
    const transactions = await Transaction.find(filter).sort({ transactionDate: -1 }).select('-__v');
    res.json(transactions);
  } catch (error) {
    res.status(500).json({ error: 'Unable to fetch transactions.' });
  }
});

app.post('/api/transactions', requireAuth, async (req, res) => {
  try {
    const { collectorId, recyclerId, materialId, weightKg, totalPrice, lotId, requestId, status, notes } = req.body;

    let resolvedRecyclerId = String(recyclerId || '');
    const callerUser = await User.findOne({ userId: req.user.uid });
    let isAuthorizedRecycler = resolvedRecyclerId === req.user.uid;
    if (!isAuthorizedRecycler && callerUser?.role === 'RECYCLER' && requestId) {
      const linkedReq = await Request.findOne({ requestId: String(requestId) });
      if (linkedReq && isMatchingRecyclerUser(callerUser, linkedReq)) {
        isAuthorizedRecycler = true;
        resolvedRecyclerId = req.user.uid;
      }
    }

    // Privacy and Access Control: Caller MUST be either collector or recycler
    if (collectorId !== req.user.uid && !isAuthorizedRecycler) {
      return res.status(403).json({ error: 'Forbidden: You cannot record transactions for other users.' });
    }

    const transactionId = req.body.transactionId || `TX-${Date.now()}-${Math.floor(Math.random() * 1000)}`;

    const txData = {
      transactionId,
      lotId: lotId ? String(lotId) : undefined,
      requestId: requestId ? String(requestId) : undefined,
      collectorId,
      recyclerId: resolvedRecyclerId,
      materialId: Number(materialId),
      weightKg: Number(weightKg),
      totalPrice: Number(totalPrice),
      status: (status || 'COMPLETED').toUpperCase(),
      notes: notes || '',
      transactionDate: req.body.transactionDate || Date.now()
    };

    const transaction = await Transaction.findOneAndUpdate(
      { transactionId },
      { $set: txData },
      { new: true, upsert: true, runValidators: true }
    ).select('-__v');

    res.status(201).json(transaction);
  } catch (error) {
    res.status(400).json({ error: error.message });
  }
});

app.put('/api/transactions/:id/status', requireAuth, async (req, res) => {
  try {
    const transaction = await Transaction.findOne({
      $or: [
        { transactionId: req.params.id },
        { _id: mongoose.Types.ObjectId.isValid(req.params.id) ? req.params.id : null }
      ]
    });

    if (!transaction) {
      return res.status(404).json({ error: 'Transaction not found.' });
    }

    if (transaction.collectorId !== req.user.uid && transaction.recyclerId !== req.user.uid) {
      return res.status(403).json({ error: 'Forbidden: You are not a party to this transaction.' });
    }

    transaction.status = (req.body.status || '').toUpperCase();
    await transaction.save();
    res.json(transaction);
  } catch (error) {
    res.status(400).json({ error: error.message });
  }
});

// --- Upgrade Requests API (Collector Submission + Admin Review) ---
app.get('/api/upgrade-requests', requireAuth, async (req, res) => {
  try {
    const filter = req.user.isAdmin ? {} : { userId: req.user.uid };
    const requests = await UpgradeRequest.find(filter)
      .sort({ dateRequested: -1 })
      .select('-__v');
    res.json(requests);
  } catch (error) {
    res.status(500).json({ error: 'Unable to retrieve upgrade requests.' });
  }
});

app.post('/api/upgrade-requests', requireAuth, async (req, res) => {
  try {
    const { recyclerName, location, dateRequested, requestId, userName, userEmail } = req.body;
    if (!recyclerName || !String(recyclerName).trim() || !location || !String(location).trim()) {
      return res.status(400).json({ error: 'recyclerName and location are required.' });
    }

    const userId = req.user.uid;
    const requestedAt = Number(dateRequested) || Date.now();
    const resolvedRequestId = requestId ? String(requestId).trim() : `${userId}_${requestedAt}`;
    const userRecord = await User.findOne({ userId });

    const existing = await UpgradeRequest.findOne({ requestId: resolvedRequestId });
    if (existing) {
      return res.status(200).json(existing);
    }

    const created = await UpgradeRequest.create({
      requestId: resolvedRequestId,
      userId,
      userName: String(userName || userRecord?.name || req.user.name || '').trim(),
      userEmail: String(userEmail || userRecord?.email || req.user.email || '').trim(),
      recyclerName: String(recyclerName).trim(),
      location: String(location).trim(),
      dateRequested: requestedAt,
      status: 'PENDING',
      updatedAt: Date.now()
    });

    res.status(201).json(created);
  } catch (error) {
    res.status(400).json({ error: error.message });
  }
});

app.put('/api/upgrade-requests/:id/status', requireAuth, requireAdmin, async (req, res) => {
  try {
    const nextStatus = String(req.body.status || '').trim().toUpperCase();
    if (!['PENDING', 'APPROVED', 'REJECTED'].includes(nextStatus)) {
      return res.status(400).json({ error: 'Invalid status. Must be PENDING, APPROVED, or REJECTED.' });
    }

    const existing = await UpgradeRequest.findOne({
      $or: [
        { requestId: req.params.id },
        { _id: mongoose.Types.ObjectId.isValid(req.params.id) ? req.params.id : null }
      ]
    });

    if (!existing) {
      return res.status(404).json({ error: 'Upgrade request not found.' });
    }

    existing.status = nextStatus;
    existing.updatedAt = Date.now();
    await existing.save();

    if (nextStatus === 'APPROVED') {
      await User.findOneAndUpdate(
        { userId: existing.userId },
        {
          $set: {
            role: 'RECYCLER',
            name: existing.recyclerName,
            location: existing.location,
            latitude: 20.5937,
            longitude: 78.9629,
            materialsHandled: 'PCB, Battery, Mobile, Cables',
            pricePerKg: 500,
            authorized: true,
            status: 'ACTIVE'
          },
          $setOnInsert: {
            userId: existing.userId,
            email: existing.userEmail || '',
            phone: ''
          }
        },
        { new: true, upsert: true, runValidators: true }
      );
    }

    res.json(existing);
  } catch (error) {
    res.status(400).json({ error: error.message });
  }
});

// --- Admin User Directory & Account Management API ---
app.get('/api/admin/users', requireAuth, requireAdmin, async (req, res) => {
  try {
    const filter = {};
    if (req.query.role) {
      const role = String(req.query.role).trim().toUpperCase();
      if (['COLLECTOR', 'RECYCLER'].includes(role)) {
        filter.role = role;
      }
    }
    if (req.query.status) {
      const status = String(req.query.status).trim().toUpperCase();
      if (['ACTIVE', 'SUSPENDED'].includes(status)) {
        filter.status = status;
      }
    }
    if (req.query.q && String(req.query.q).trim()) {
      const regex = new RegExp(escapeRegex(String(req.query.q).trim()), 'i');
      filter.$or = [
        { name: regex },
        { email: regex },
        { phone: regex },
        { userId: regex }
      ];
    }

    const users = await User.find(filter).sort({ createdAt: -1 }).select('-__v');
    res.json(users);
  } catch (error) {
    res.status(500).json({ error: 'Unable to retrieve users.' });
  }
});

app.put('/api/admin/users/:id', requireAuth, requireAdmin, async (req, res) => {
  try {
    const targetId = String(req.params.id || '').trim();
    if (!targetId || targetId === 'admin_id') {
      return res.status(403).json({ error: 'Forbidden: Cannot modify reserved administrator account.' });
    }

    const existing = await User.findOne({ userId: targetId });
    if (!existing) {
      return res.status(404).json({ error: 'User not found.' });
    }

    const updates = {};
    if (req.body.name != null) {
      const name = String(req.body.name).trim();
      if (!name) return res.status(400).json({ error: 'User name cannot be empty.' });
      updates.name = name;
    }
    if (req.body.phone != null) {
      updates.phone = String(req.body.phone).trim();
    }
    if (req.body.role != null) {
      const nextRole = String(req.body.role).trim().toUpperCase();
      if (nextRole === 'ADMIN') {
        return res.status(403).json({ error: 'Forbidden: Cannot assign ADMIN role via user directory.' });
      }
      if (!['COLLECTOR', 'RECYCLER'].includes(nextRole)) {
        return res.status(400).json({ error: 'Invalid role. Must be COLLECTOR or RECYCLER.' });
      }
      updates.role = nextRole;
      if (nextRole === 'COLLECTOR') {
        updates.authorized = false;
      } else if (req.body.authorized == null) {
        updates.authorized = existing.authorized || true;
      }
    }
    if (req.body.status != null) {
      const nextStatus = String(req.body.status).trim().toUpperCase();
      if (!['ACTIVE', 'SUSPENDED'].includes(nextStatus)) {
        return res.status(400).json({ error: 'Invalid status. Must be ACTIVE or SUSPENDED.' });
      }
      updates.status = nextStatus;
    }
    if (req.body.authorized != null) {
      updates.authorized = Boolean(req.body.authorized);
    }
    if (req.body.location != null) {
      updates.location = String(req.body.location).trim();
    }
    if (req.body.materialsHandled != null) {
      updates.materialsHandled = String(req.body.materialsHandled).trim();
    }
    if (req.body.pricePerKg != null && !Number.isNaN(Number(req.body.pricePerKg))) {
      updates.pricePerKg = Number(req.body.pricePerKg);
    }

    const updated = await User.findOneAndUpdate(
      { userId: targetId },
      { $set: updates },
      { new: true, runValidators: true }
    ).select('-__v');

    res.json(updated);
  } catch (error) {
    res.status(400).json({ error: error.message });
  }
});

app.delete('/api/admin/users/:id', requireAuth, requireAdmin, async (req, res) => {
  try {
    const targetId = String(req.params.id || '').trim();
    if (!targetId || targetId === 'admin_id') {
      return res.status(403).json({ error: 'Forbidden: Administrator account cannot be deleted.' });
    }

    const existing = await User.findOne({ userId: targetId });
    if (!existing) {
      return res.status(404).json({ error: 'User not found.' });
    }

    await deleteUserCascade(targetId);
    res.json({ success: true, message: 'User account and pending records deleted by administrator.' });
  } catch (error) {
    res.status(500).json({ error: 'Failed to delete user account.' });
  }
});

// Global 404 Handler for Unrecognized Endpoints
app.use((req, res) => {
  res.status(404).json({ error: 'Endpoint not found.' });
});

// Global Error Handler (Sanitizes Error Details)
app.use((err, req, res, next) => {
  console.error('Unhandled server error:', err);
  res.status(500).json({ error: 'An unexpected internal error occurred.' });
});

const PORT = process.env.PORT || 5000;
if (require.main === module) {
  app.listen(PORT, () => {
    console.log(`Secured Warbage Server running on port ${PORT}`);
  });
}

module.exports = app;
