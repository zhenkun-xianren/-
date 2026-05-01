#ifndef __LORA_H__
#define __LORA_H__


#include "main.h"
#include "usart.h"

#define Lora_printf Usart3_printf
#define LORA_MDO_PORT GPIO

void Lora_Init(void);


#endif



