import http from "node:http";
import handler from "./handler.js";

const PORT = Number(process.env.PORT) || 8082;

const server = http.createServer((req, res) => {
  handler(req, res);
});

server.listen(PORT, () => {
  console.log(`AfterLife Recommendations API listening on http://localhost:${PORT}`);
});
