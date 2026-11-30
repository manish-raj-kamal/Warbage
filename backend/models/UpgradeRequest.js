const mongoose = require('mongoose');

const upgradeRequestSchema = new mongoose.Schema({
  requestId: { type: String, required: true, unique: true, index: true },
  userId: { type: String, required: true, index: true },
  userName: { type: String, trim: true, default: '' },
  userEmail: { type: String, trim: true, default: '' },
  recyclerName: { type: String, required: true, trim: true },
  location: { type: String, required: true, trim: true },
  dateRequested: { type: Number, required: true },
  status: {
    type: String,
    uppercase: true,
    enum: ['PENDING', 'APPROVED', 'REJECTED'],
    default: 'PENDING',
    index: true
  },
  updatedAt: { type: Number, default: Date.now }
});

module.exports = mongoose.model('UpgradeRequest', upgradeRequestSchema);

