const net = require('net');

let scrapes = 0;

function startMetrics(port) {
  const server = net.createServer((socket) => {
    scrapes += 1;
    socket.end(`node_shop_uptime_seconds ${Math.round(process.uptime())}\nnode_shop_metrics_scrapes_total ${scrapes}\n`);
  });
  server.listen(port, '127.0.0.1');
  return server;
}

module.exports = { startMetrics };
