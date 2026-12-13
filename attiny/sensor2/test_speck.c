#include <stdio.h>
#include "speck.h"
#include "proto.h"
int main(void)
{   /* Speck64/128 vector from the Speck paper */
    uint32_t k[4] = {0x03020100,0x0b0a0908,0x13121110,0x1b1a1918};
    uint32_t x = 0x3b726574, y = 0x7475432d;
    speck_encrypt(k,&x,&y);
    printf("%08x %08x (expect 8c6fa548 454e028b)\n", x, y);
    int ok = x==0x8c6fa548 && y==0x454e028b;
    speck_decrypt(k,&x,&y);
    ok &= x==0x3b726574 && y==0x7475432d;
    puts(ok ? "OK" : "FAIL");
    {   /* DHT22: 65.2 %RH, -10.1 degC, checksum */
        uint8_t d[5] = {0x02, 0x8c, 0x80, 0x65, 0};
        int16_t t; uint16_t h;
        d[4] = d[0] + d[1] + d[2] + d[3];
        ok &= dht22_decode(d, &t, &h) && t == -101 && h == 652;
        d[4]++;
        ok &= !dht22_decode(d, &t, &h);
        puts(ok ? "DHT OK" : "DHT FAIL");
    }
    return !ok;
}
