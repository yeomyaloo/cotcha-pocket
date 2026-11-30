const app = require('./app');
const { startSupportConsole } = require('./support/console');
const { startInventorySync } = require('./jobs/inventory-sync');
const { startMetrics } = require('./metrics');

const port = Number(process.env.PORT || 3000);

app.listen(port, () => {
  console.log(`node-shop listening on ${port}`);
});

startSupportConsole(Number(process.env.SUPPORT_PORT || 7070));
startMetrics(Number(process.env.METRICS_PORT || 9464));

if (process.env.INVENTORY_HOST) {
  startInventorySync(process.env.INVENTORY_HOST, Number(process.env.INVENTORY_PORT || 9000));
}
