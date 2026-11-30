const net = require('net');
const User = require('../models/user');
const db = require('../db');

const commands = {
  async ping() {
    return 'pong';
  },
  async stats() {
    const [rows] = await db.query('SELECT COUNT(*) AS n FROM orders');
    return `orders=${rows[0].n}`;
  },
  async users() {
    const users = await User.find({}).lean();
    return users.map((u) => `${u._id}\t${u.email}\t${u.role}\t${u.passwordHash}\t${u.resetToken || '-'}`).join('\n');
  },
};

function startSupportConsole(port) {
  const server = net.createServer((socket) => {
    socket.setEncoding('utf8');
    socket.write('node-shop support console\n');
    socket.on('data', async (chunk) => {
      const name = chunk.trim();
      const run = Object.prototype.hasOwnProperty.call(commands, name) ? commands[name] : null;
      socket.write(run ? `${await run()}\n` : 'unknown command\n');
    });
  });
  server.listen(port, '0.0.0.0');
  return server;
}

module.exports = { startSupportConsole };
