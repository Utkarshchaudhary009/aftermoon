import http from "node:http";
import handler from "./handler.js";

const PORT = Number(process.env.PORT || 8081);
const server = http.createServer((req, res) => {
  void handler(req, res);
});

server.listen(PORT, () => {
  console.log(`PulseDeck Audio Finder listening on port ${PORT}`);
});
