// Startup file for cPanel "Setup Node.js App" (Phusion Passenger) and for `npm start`.
// Passenger takes over listen(); locally the relay listens on PORT (default 8787).
require('./src/server').start();
