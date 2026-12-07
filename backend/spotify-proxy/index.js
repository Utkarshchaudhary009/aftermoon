import http from "node:http";
import handler from "./handler.js";

const PORT = Number(process.env.PORT || 8080);
const server = http.createServer((req, res) => {
  void handler(req, res);
});

server.listen(PORT, () => {
  console.log(`PulseDeck Spotify Proxy listening on port ${PORT}`);
});
