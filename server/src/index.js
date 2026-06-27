import http from 'node:http';
import { URL } from 'node:url';

const port = Number(process.env.PORT || 3001);

const mockAnalysis = {
    algorithmName: 'Bubble Sort',
    algorithmType: 'Sorting',
    timeComplexity: { worst: 'O(n²)', average: 'O(n²)', best: 'O(n)' },
    spaceComplexity: { overall: 'O(1)', nestedLoops: 2, recursive: false },
    suggestions: [{ text: 'Replace Bubble Sort with Merge Sort.', speedup: '14x' }],
    graphData: [
        { n: 0, current: 0, optimized: 0 },
        { n: 10, current: 100, optimized: 33 },
        { n: 20, current: 400, optimized: 86 },
        { n: 40, current: 1600, optimized: 212 },
        { n: 60, current: 3600, optimized: 354 },
        { n: 80, current: 6400, optimized: 507 },
        { n: 100, current: 10000, optimized: 664 },
    ],
    spaceData: [
        { name: 'Stack', value: 10 },
        { name: 'Heap', value: 22 },
        { name: 'Auxiliary', value: 6 },
    ],
};

function sendJson(response, statusCode, payload) {
    response.writeHead(statusCode, {
        'Content-Type': 'application/json; charset=utf-8',
        'Access-Control-Allow-Origin': '*',
        'Access-Control-Allow-Headers': 'Content-Type',
        'Access-Control-Allow-Methods': 'GET,POST,OPTIONS',
    });
    response.end(JSON.stringify(payload));
}

const server = http.createServer((request, response) => {
    const requestUrl = new URL(request.url || '/', 'http://localhost');
    const pathname = requestUrl.pathname;

    if (request.method === 'OPTIONS') {
        response.writeHead(204, {
            'Access-Control-Allow-Origin': '*',
            'Access-Control-Allow-Headers': 'Content-Type',
            'Access-Control-Allow-Methods': 'GET,POST,OPTIONS',
        });
        response.end();
        return;
    }

    if (request.method === 'GET' && pathname === '/health') {
        sendJson(response, 200, { ok: true, service: 'algologs-server' });
        return;
    }

    if (request.method === 'POST' && pathname === '/api/analyze') {
        let body = '';

        request.on('data', (chunk) => {
            body += chunk;
        });

        request.on('end', () => {
            try {
                JSON.parse(body || '{}');
                sendJson(response, 200, mockAnalysis);
            } catch {
                sendJson(response, 400, { error: 'Invalid JSON payload.' });
            }
        });

        return;
    }

    sendJson(response, 404, { error: 'Not found' });
});

server.listen(port, () => {
    console.log(`algologs server running on http://localhost:${port}`);
});
