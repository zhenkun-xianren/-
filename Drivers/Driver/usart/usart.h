#ifndef __USART_H
#define __USART_H

#include "main.h"


#define USART3_RXBUFFERSIZE 20

#define USART3_TX_PIN       GPIO_PIN_10
#define USART3_TX_PORT      GPIOB
#define USART3_RX_PIN       GPIO_PIN_11
#define USART3_RX_PORT      GPIOB

void USART3_Init(uint32_t sclk, uint32_t baudrate);
void Usart3_printf(const char *fmt, ...);
void usart3_timer_callback(void *param);
void USART3_ParseDataTask(void *param);

#endif
