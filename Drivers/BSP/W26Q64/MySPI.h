#ifndef __MYSPI_H
#define __MYSPI_H
#include "main.h"


#define W25Q64_CS_PORT GPIOA
#define W25Q64_CS_PIN GPIO_PIN_8
#define W25Q64_MISO_PORT GPIOA
#define W25Q64_MISO_PIN GPIO_PIN_11
#define W25Q64_MOSI_PORT GPIOA
#define W25Q64_MOSI_PIN GPIO_PIN_15
#define W25Q64_CLK_PORT GPIOA
#define W25Q64_CLK_PIN GPIO_PIN_12

void MySPI_Init(void);
void MySPI_Start(void);
void MySPI_Stop(void);
uint8_t MySPI_SwapByte(uint8_t ByteSend);

#endif
