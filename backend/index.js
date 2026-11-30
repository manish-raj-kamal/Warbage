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

// --- Google Firebase Public Certificate Cache for Token Verification ---
const FIREBASE_PROJECT_ID = process.env.FIREBASE_PROJECT_ID || 'warbage-c6edc';
const WARBAGE_APP_KEY = process.env.WARBAGE_APP_KEY || 'warbage-android-v1';
const ADMIN_API_SECRET = process.env.ADMIN_API_SECRET || 'warbage-admin-2026';
const ALLOW_DEMO = process.env.ALLOW_DEMO_ACCOUNTS !== 'false';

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
 * Validates Firebase Token, Demo Token, or Client Secret.
 */
async function requireAuth(req, res, next) {
  const authHeader = req.headers.authorization;
  const clientAppKey = req.headers['x-app-key'];

  if (!authHeader || !authHeader.startsWith('Bearer ')) {
    return res.status(401).json({ error: 'Unauthorized: Missing or invalid Authorization Bearer token.' });
  }

  const token = authHeader.substring(7).trim();

  // 0. Check Admin Token
  if (token.startsWith('admin:')) {
    const providedSecret = token.substring(6).trim();
    const expectedBuf = Buffer.from(ADMIN_API_SECRET, 'utf8');
    const providedBuf = Buffer.from(providedSecret, 'utf8');
    if (
      expectedBuf.length !== providedBuf.length ||
      !crypto.timingSafeEqual(expectedBuf, providedBuf)
    ) {
      return res.status(401).json({ error: 'Unauthorized: Invalid admin credentials.' });
    }
    if (clientAppKey !== WARBAGE_APP_KEY) {
      return res.status(403).json({ error: 'Forbidden: Invalid application key.' });
    }
    req.user = {
      uid: 'admin_id',
      email: 'admin@warbage.eco',
      name: 'Administrator',
      isAdmin: true
    };
    return next();
  }

  // 1. Check Demo Accounts (for Play Store testing / offline test mode)
  if (token.startsWith('demo:')) {
    if (!ALLOW_DEMO) {
      return res.status(403).json({ error: 'Demo accounts are disabled in this environment.' });
    }
    const demoUid = token.substring(5).trim();
    if (!demoUid) {
      return res.status(401).json({ error: 'Invalid demo user id.' });
    }
    req.user = {
      uid: demoUid,
      email: `${demoUid}@warbage.eco`,
      isDemo: true
    };
    return next();
  }

  // 2. Check Firebase ID Token
  try {
    const decoded = await verifyFirebaseToken(token);
    req.user = decoded;
    return next();
  } catch (err) {
    // Fallback: If token couldn't be validated against Google certs due to network, check client key
    if (clientAppKey === WARBAGE_APP_KEY && process.env.NODE_ENV !== 'production') {
      try {
        const payload = JSON.parse(Buffer.from(token.split('.')[1], 'base64').toString('utf8'));
        if (payload.sub) {
          req.user = { uid: payload.sub, email: payload.email || '', isDevFallback: true };
          return next();
        }
      } catch (_) {}
    }

    console.warn('Auth token verification failed:', err.message);
    return res.status(401).json({ error: `Unauthorized: Authentication failed (${err.message}).` });
  }
}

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

// --- Users API (Strict Data Isolation & Privacy) ---
app.get('/api/users', requireAuth, async (req, res) => {
  try {
    // Case 1: Directory lookup for recyclers (public map / recycler list)
    if (req.query.role === 'RECYCLER') {
      // ONLY return public fields needed for discovery; NEVER return emails or phone numbers
      const recyclers = await User.find({ role: 'RECYCLER' })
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
          authProvider: 'admin'
        }]);
      }
      const user = await User.findOne({ userId: req.query.userId }).select('-__v -_id');
      return res.json(user ? [user] : []);
    }

    // Prohibit dumping all users
    return res.status(403).json({ error: 'Forbidden: Unauthorized user directory query.' });
  } catch (error) {
    res.status(500).json({ error: 'Failed to retrieve user data.' });
  }
});

app.post('/api/users', requireAuth, async (req, res) => {
  try {
    const authenticatedUid = req.user.uid;
    const bodyUserId = req.body.userId;

    // Strict validation: user can only upsert their OWN profile
    if (bodyUserId && bodyUserId !== authenticatedUid) {
      return res.status(403).json({ error: 'Forbidden: Cannot create or modify profile for another user ID.' });
    }

    // Sanitize payload: users cannot grant themselves 'authorized' status
    const existingUser = await User.findOne({ userId: authenticatedUid });
    const updateData = {
      ...req.body,
      userId: authenticatedUid,
      email: req.user.email || req.body.email
    };
    delete updateData.authorized; // Protected field
    // Preserve admin-approved RECYCLER role if a stale client sends COLLECTOR
    if (existingUser?.role === 'RECYCLER' && updateData.role === 'COLLECTOR') {
      updateData.role = 'RECYCLER';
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
    if (targetId !== req.user.uid) {
      return res.status(403).json({ error: 'Forbidden: You may only delete your own account.' });
    }

    // 1. Delete user profile
    await User.findOneAndDelete({ userId: targetId });

    // 2. Remove open lots created by this user
    await Lot.deleteMany({ collectorId: targetId, status: 'OPEN' });

    // 3. Cancel pending pickup requests
    await Request.updateMany(
      { collectorId: targetId, status: 'PENDING' },
      { status: 'REJECTED', updatedAt: Date.now() }
    );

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

app.put('/api/upgrade-requests/:id/status', requireAuth, async (req, res) => {
  try {
    if (!req.user.isAdmin) {
      return res.status(403).json({ error: 'Forbidden: Admin access required.' });
    }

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
            authorized: true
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
