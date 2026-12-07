/* TCP server AVR ISP programátoru (STK500v1 pro avrdude, port ISP_TCP_PORT). */
#ifndef ISP_SERVER_H
#define ISP_SERVER_H
#include <stdbool.h>
#include <stdint.h>

bool isp_server_start(uint16_t port);
bool isp_server_step(void);     /* z hlavní smyčky; true, když něco zpracoval */
bool isp_server_active(void);   /* je připojený klient */

#endif
