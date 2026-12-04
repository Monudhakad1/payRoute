/** @type {import('next').NextConfig} */
const api = process.env.PAYROUTE_API_URL ?? "http://localhost:8080";

const nextConfig = {
  output: "standalone",
  // The browser only ever talks to the console's own origin; Next proxies to PayRoute.
  async rewrites() {
    return [{ source: "/api/payroute/:path*", destination: `${api}/:path*` }];
  },
};

export default nextConfig;
